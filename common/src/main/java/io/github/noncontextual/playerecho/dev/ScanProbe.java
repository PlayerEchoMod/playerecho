package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.unit.BotUnit;

import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * G2 测量（docs/design/scan_rings.md §2）：debug 类别 prof 且剖析开着时才记，只写 BrainSystem 计数器（perf_counters_*.csv），不改行为。
 * 选目标：每次调用的分支、过手的候选数与距离带、视线次数、耗时按候选数分桶、结果变了时新目标的距离带与来源。
 * 威胁扫描（SnapshotBuilder.threats，不改那个文件）：本兵 begin 末尾按同一半径（32 格）把玩家索引再走一遍数候选（友 / 敌、距离带、帧条件），
 * 耗时从剖析键 host:threats 的那一笔配对（同一兵 begin 之后紧接着就是 threats）；威胁集合变没变在 contractFacts 里比
 */
public final class ScanProbe {
    public static final boolean ON = io.github.noncontextual.playerecho.brain.core.DebugCat.PROF.on;
    static final double THREAT_RADIUS = 32;
    private static int pendingThreatCands = -1;
    private static final Map<UUID, long[]> LAST_THREATS = new HashMap<>();

    public static void clearRuntime() {
        pendingThreatCands = -1;
        LAST_THREATS.clear();
    }

    static {
        if (ON) Prof.profTap = (key, ns) -> {
            if ("host:threats".equals(key) && pendingThreatCands >= 0) {
                Prof.count("scan:thr:ns:n=" + nBand(pendingThreatCands), ns);
                pendingThreatCands = -1;
            }
        };
    }

    private ScanProbe() {}

    static boolean on() {
        return ON && Prof.profile && !io.github.noncontextual.playerecho.brain.mt.Mt.on;
    }

    public static String band(double d) {
        return d <= 8 ? "le8" : d <= 16 ? "8-16" : d <= 32 ? "16-32" : d <= 64 ? "32-64" : "gt64";
    }

    static String nBand(int n) {
        return n == 0 ? "0" : n <= 4 ? "1-4" : n <= 16 ? "5-16" : n <= 64 ? "17-64" : n <= 128 ? "65-128" : "gt128";
    }

    /** 选目标一次调用：branch = hunt / retained / scan / none（没扫描也没有保持）；offered = 进 Scan 的候选数；rays = 本次投的视线 */
    public static void select(String branch, int offered, int rays, int visTests, long ns, boolean changed, double newDist, String source) {
        Prof.count("scan:sel:calls:" + branch, 1);
        Prof.count("scan:sel:offered", offered);
        Prof.count("scan:sel:ns:n=" + nBand(offered), ns);
        Prof.count("scan:sel:ns:" + branch, ns);
        Prof.count("scan:sel:rays", rays);
        Prof.count("scan:sel:visTests", visTests);
        if (changed) Prof.count("scan:sel:change:" + source + ":" + (Double.isNaN(newDist) ? "none" : band(newDist)), 1);
    }

    /** 选目标里的听声（listenSounds，听觉开着、有目标或在追猎时每 tick）：全世界上次轮询以来的声音逐条过一遍，不按距离索引 */
    public static void sounds(int total, int audible, long ns) {
        Prof.count("scan:snd:total", total);
        Prof.count("scan:snd:audible", audible);
        Prof.count("scan:snd:ns:n=" + nBand(total), ns);
    }

    /** 听觉关着（hearing_off.md）：本该听声的一次调用（有目标或在追猎）没听；total / audible 记 0，便于和开着的轮次对表 */
    public static void soundsOff() {
        Prof.count("scan:snd:off", 1);
        Prof.count("scan:snd:total", 0);
        Prof.count("scan:snd:audible", 0);
    }

    /** 选目标扫描里一名过了敌我 / 约束过滤、进 Scan 的候选 */
    public static void offered(double dist) {
        Prof.count("scan:sel:candDist:" + band(dist), 1);
    }

    /** begin 末尾：威胁扫描会走的那些候选（同半径玩家索引），记数量 / 距离带 / 敌我 / 帧条件，并计时这一遍「走网格 + 读帧」本身 */
    public static void threatCandidates(BotUnit u, ServerPlayer p, long tick) {
        if (!(p.level() instanceof ServerLevel w)) return;
        int[] n = {0}, enemies = {0}, frameHigh = {0}, frameNear = {0};
        double px = p.getX(), py = p.getY(), pz = p.getZ();
        long t0 = System.nanoTime();
        PlayerIndex.query(w, px, py, pz, THREAT_RADIUS, e -> {
            if (e == p) return;
            n[0]++;
            WorldTape.Frame f = WorldTape.peek(e, tick, tick - 2);
            if (f != null) {
                boolean high = f.y - py >= 2;
                if (high && ("mace".equals(f.mainClass) || f.gliding)) frameHigh[0]++;
                else if (!high && "mace".equals(f.mainClass) && Math.hypot(f.x - px, f.z - pz) <= 6) frameNear[0]++;
            }
        });
        long walk = System.nanoTime() - t0;
        Prof.count("scan:thr:walkFrameNs", walk);
        PlayerIndex.query(w, px, py, pz, THREAT_RADIUS, e -> {
            if (e == p) return;
            Prof.count("scan:thr:candDist:" + band(Math.sqrt(p.distanceToSqr(e))), 1);
            if (u.hostileTo(p, e)) enemies[0]++;
        });
        Prof.count("scan:thr:cand", n[0]);
        Prof.count("scan:thr:enemy", enemies[0]);
        Prof.count("scan:thr:frameHigh", frameHigh[0]);
        Prof.count("scan:thr:frameNear", frameNear[0]);
        pendingThreatCands = n[0];
    }

    /** contractFacts：本兵威胁集合（高处 + 地面）与上一次决策比变没变；变了时新进来的那名离自己多远 */
    public static void threatSet(UUID id, io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        int k = s.threats.size() + s.groundThreats.size();
        long[] now = new long[k];
        int i = 0;
        for (var v : s.threats) now[i++] = v.id;
        for (var v : s.groundThreats) now[i++] = v.id;
        java.util.Arrays.sort(now);
        long[] before = LAST_THREATS.put(id, now);
        Prof.count("scan:thr:decisions", 1);
        if (before == null || java.util.Arrays.equals(before, now)) return;
        Prof.count("scan:thr:change", 1);
        var self = s.self.pos;
        for (var list : java.util.List.of(s.threats, s.groundThreats))
            for (var v : list)
                if (java.util.Arrays.binarySearch(before, v.id) < 0)
                    Prof.count("scan:thr:newDist:" + band(Math.sqrt(Math.pow(v.pos.x() - self.x(), 2) + Math.pow(v.pos.y() - self.y(), 2) + Math.pow(v.pos.z() - self.z(), 2))), 1);
    }

    public static double dist(ServerPlayer p, LivingEntity e) {
        return e == null ? Double.NaN : p.distanceTo(e);
    }
}
