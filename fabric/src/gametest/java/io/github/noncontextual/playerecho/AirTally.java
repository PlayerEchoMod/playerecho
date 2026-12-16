package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

/**
 * research/airborne：「腾空且没疾跑」的来源拆解（param_audit_1119 §3 第 1 项）。口径同参数审计：移动 tick = 往后 4 tick 水平位移 / 4 ≥ 0.05，
 * 连续腾空 &gt; 30 tick 的整段不算；疾跑 = 服务端疾跑标志（录像 meta 记的就是它）。每个「腾空不疾跑」的移动 tick 归到它那一段腾空的来源：
 * ① 起跳时就没疾跑；② 空中 / 起跳那一 tick 被我们的代码松了 W 停掉疾跑；③ 原版停疾跑（撞墙、饥饿）；④ 没起跳的下落时没疾跑。
 * 测试每个 tick 调 {@link #sample}，结束调 {@link #report}
 */
final class AirTally {
    private record Rec(double x, double y, double z, boolean og, boolean sp, int diag, String jumpBy) {}

    private final Map<UUID, List<Rec>> recs = new HashMap<>();

    void sample(ServerPlayer p) {
        BotInput in = BotInput.of(p);
        recs.computeIfAbsent(p.getUUID(), k -> new ArrayList<>())
                .add(new Rec(p.getX(), p.getY(), p.getZ(), p.onGround(), p.isSprinting(), in.sprintDiag, in.headJumpBy));
    }

    static String why(int diag) {
        int w = diag >> 10 & 15;
        return w < BotInput.WHY_NAMES.length ? BotInput.WHY_NAMES[w] : "?" + w;
    }

    static String cut(int diag) {
        int c = diag & 15;
        return c < BotInput.CUT_NAMES.length ? BotInput.CUT_NAMES[c] : "?" + c;
    }

    /** 停疾跑的那一 tick（头前客户端疾跑、头后不疾跑）的原因 */
    static String dropCause(int diag) {
        boolean noFwd = (diag & 32) == 0, coll = (diag & 256) != 0, hunger = (diag & 512) == 0;
        if (noFwd) return "W:" + cut(diag) + "/" + why(diag);
        if (coll) return "vanilla:collision";
        if (hunger) return "vanilla:hunger";
        return "other";
    }

    /** 记录在某 tick 前后找客户端从疾跑变成不疾跑的那条输入头记录（测试 tick 与玩家 tick 的先后不定，前后各看 1 tick） */
    private static Rec dropAt(List<Rec> r, int j) {
        for (int k = j; k >= Math.max(0, j - 2); k--) if ((r.get(k).diag & 64) != 0 && (r.get(k).diag & 128) == 0) return r.get(k);
        if (j + 1 < r.size() && (r.get(j + 1).diag & 64) != 0 && (r.get(j + 1).diag & 128) == 0) return r.get(j + 1);
        return null;
    }

    String report(String tag) {
        int moving = 0, walkAir = 0, sprintAir = 0;
        Map<String, Integer> cls = new TreeMap<>(), sub = new TreeMap<>();
        for (List<Rec> r : recs.values()) {
            int n = r.size();
            boolean[] flying = new boolean[n];
            for (int k = 0; k < n; ) {
                if (r.get(k).og) { k++; continue; }
                int j = k;
                while (j < n && !r.get(j).og) j++;
                if (j - k > 30) for (int q = k; q < j; q++) flying[q] = true;
                k = j;
            }
            String runCls = null, runSub = null;
            int runStart = -1;
            for (int k = 0; k + 4 < n; k++) {
                Rec a = r.get(k);
                if (a.og) { runStart = -1; continue; }
                if (runStart < 0) {
                    // 新的一段腾空：k0 = 离地前最后一个着地 tick
                    runStart = k;
                    int k0 = k - 1;
                    Rec g = k0 >= 0 ? r.get(k0) : a;
                    boolean rise = k0 >= 0 && k + 2 < n && r.get(k + 2).y - g.y > 0.25;
                    String jb = null;
                    for (int q = Math.max(0, k0 - 1); q <= Math.min(n - 1, k); q++) if (r.get(q).jumpBy != null) jb = r.get(q).jumpBy;
                    if (a.sp) {
                        runCls = null;   // 起跳时在疾跑：之后若松了，在松的那一 tick 归类
                        runSub = null;
                    } else if (g.sp) {
                        Rec d = dropAt(r, k);
                        runCls = "2 takeoff-drop";
                        runSub = d == null ? "?" : dropCause(d.diag);
                    } else if (rise) {
                        runCls = "1 jump-no-sprint";
                        runSub = (jb == null ? "?" : jb) + "/" + why(g.diag);
                    } else {
                        runCls = "4 fall-no-sprint";
                        runSub = why(g.diag) + "/" + cut(g.diag);
                    }
                } else if (runCls == null && !a.sp) {
                    Rec d = dropAt(r, k);
                    String c = d == null ? "?" : dropCause(d.diag);
                    runCls = c.startsWith("vanilla") ? "3 vanilla-drop" : "2 midair-drop";
                    runSub = c;
                }
                if (flying[k]) continue;
                double v4 = Math.hypot(r.get(k + 4).x - a.x, r.get(k + 4).z - a.z) / 4;
                if (v4 < 0.05) continue;
                moving++;
                if (a.sp) { sprintAir++; continue; }
                walkAir++;
                cls.merge(runCls == null ? "?" : runCls, 1, Integer::sum);
                sub.merge((runCls == null ? "?" : runCls.substring(0, 1)) + " " + runSub, 1, Integer::sum);
            }
            // 着地的移动 tick 也算进分母
            for (int k = 0; k + 4 < n; k++) {
                Rec a = r.get(k);
                if (!a.og) continue;
                double v4 = Math.hypot(r.get(k + 4).x - a.x, r.get(k + 4).z - a.z) / 4;
                if (v4 >= 0.05) moving++;
            }
        }
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "AIRTALLY %s moving=%d walkAir=%d (%.3f) sprintAir=%d (%.3f) |", tag, moving, walkAir,
                walkAir / (double) Math.max(1, moving), sprintAir, sprintAir / (double) Math.max(1, moving)));
        for (var e : cls.entrySet()) b.append(String.format(Locale.ROOT, " [%s] %d (%.3f)", e.getKey(), e.getValue(), e.getValue() / (double) Math.max(1, moving)));
        b.append(" | sub:");
        for (var e : sub.entrySet()) b.append(String.format(Locale.ROOT, " {%s}=%d", e.getKey(), e.getValue()));
        SoldierGameTests.log("%s", b.toString());
        return b.toString();
    }
}
