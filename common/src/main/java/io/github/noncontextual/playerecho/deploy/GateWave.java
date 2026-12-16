package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.world.TargetKind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;

/**
 * 一波出兵门（boss 出场、增援、突袭、图腾弹出波；作者 11-15 试玩：「应该先让玩家都加载完再出兵」「每一波应当全部开完再出兵再关」）：
 * 几批门（各自走现成的开门）全部开完 → 从池里调待命平台上已经在的兵，每一批的那一份进它自己的临时编队（空着、没有模板的第 1–26 队）；
 * **不生成**（作者 11-15 试玩：中途生成卡服；boss 的兵是召唤时一次生成好的预备队，玩家自动化只用他已经生成的）→ 站稳 SETTLE tick
 * → 每一批只从自己的门出自己那一份，一波全出 → 最后一名出门后等 linger tick 再按关门顺序关。
 * 一座门都没开出来的批次那一份并进门最多的那一批；整波一座都没开出来时在首领身边开一批后备门（现成的开门，贴地 2 座）。
 * 门都关了以后临时编队里的兵回各自的池（不占玩家的编队）。成本：每 tick O(活着的波数 × 批数)，生成 / 调兵只在开完门的那一刻
 */
public final class GateWave {
    /** 生成的兵上线后再等这么久才出兵（皮肤、kit、背包整理都落定） */
    static final int SETTLE = 20;
    /** 兵一直没上齐也不再等：生成后这么久照样出兵 */
    static final int JOIN_TIMEOUT = 400;

    private static final class Part {
        final GateBatches.Batch batch;
        final int squad;
        /** UNIFY1211 §2：出口批（只开门进门网，不出兵） */
        boolean exit;

        Part(GateBatches.Batch batch, int squad) {
            this.batch = batch;
            this.squad = squad;
        }
    }

    public interface WaveRoster extends GateArmy {
        int temporarySquadLimit();
        boolean freeSquad(int squad);
        boolean hasMembers(int squad);
        void resetTemporarySquad(int squad);
        void calmTemporarySquad(int squad);
        int standby();
        String life(String name);
        int pullNamed(int squad, List<String> names, java.util.function.IntPredicate reserved);
        void releaseTemporarySquad(int squad);
        /** 临时编队里还被扣在待命平台上（没穿门）的兵数；门都关了时读，回池前（GW1211） */
        default int stillHeld(int squad) { return 0; }
    }

    final WaveRoster army;
    final UUID leader;
    final String label;
    private final List<Part> parts = new ArrayList<>();
    private boolean staged, fallbackTried;
    /** 这一波想要几座门、以哪里为家（门开得不够时在家附近补开，最多 MORE 次）、补开用的设置 */
    private int wantGates, more;
    private BlockPos home;
    private StrikeSettings base;
    private int jitter, linger = 20;
    private final java.util.Map<String, String> roster = new java.util.LinkedHashMap<>();
    /** 一座门都没开出来、这一波作罢时调（AutoSkills：退回冷却，5 秒后再试） */
    public Runnable nothing;
    static final int MORE = 3;
    private int stagedAt = -1, readyAt = -1;
    /** 测试读：这一波一共开了几座门、生成 / 调来了几名 */
    public int gates, sent;
    private static final List<GateWave> LIVE = new ArrayList<>();
    private static IntUnaryOperator heightWindow = fallback -> fallback;
    private static Predicate<String> traceReserve = faction -> false;

    public static void configure(IntUnaryOperator window, Predicate<String> traceReserveArmy) {
        heightWindow = window;
        traceReserve = traceReserveArmy;
    }

    private GateWave(WaveRoster army, UUID leader, String label) {
        this.army = army;
        this.leader = leader;
        this.label = label;
    }

    public static List<GateWave> live() {
        return List.copyOf(LIVE);
    }

    static void clear() {
        LIVE.clear();
    }

    /** 撤掉这支军队还在进行的波（JamatoBoss/BossSummons 收尾：终止未关门批次并归还临时编队） */
    public static void drop(WaveRoster army) {
        for (GateWave w : List.copyOf(LIVE)) {
            if (w.army == army) w.abort();
        }
    }

    public void abort() {
        if (!LIVE.remove(this)) return;
        for (Part part : parts) {
            GateBatches.demolish(part.batch);
            army.releaseTemporarySquad(part.squad);
        }
    }

    static java.util.Map<String, String> selectLives(List<String> names,
                                                     java.util.function.Function<String, String> life, Set<String> held) {
        var result = new java.util.LinkedHashMap<String, String>();
        var used = new java.util.HashSet<>(held);
        for (String name : names) {
            String current = life.apply(name);
            if (current != null && used.add(current)) result.put(name, current);
        }
        return result;
    }

    public static boolean selected(String name) {
        for (GateWave wave : LIVE) {
            String life = wave.roster.get(name);
            if (life != null && life.equals(wave.army.life(name))) return true;
        }
        return false;
    }

    public static GateWave open(MinecraftServer server, WaveRoster army, ServerPlayer leader, List<BlockPos> centres,
                                List<StrikeSettings> settings, List<String> names, int jitter, String label, int linger, int exitFrom) {
        GateWave w = new GateWave(army, leader.getUUID(), label);
        w.home = centres.get(0);
        w.base = StrikeSettings.copy(settings.get(0));
        w.base.placement = StrikeSettings.Placement.SURFACE;
        w.jitter = jitter;
        w.linger = linger;
        for (StrikeSettings s : settings) w.wantGates += s.gates * Math.max(1, s.layers);
        var held = LIVE.stream().flatMap(wave -> wave.roster.values().stream()).collect(java.util.stream.Collectors.toSet());
        w.roster.putAll(selectLives(names, army::life, held));
        if (!names.isEmpty() && w.roster.isEmpty()) return null;
        Set<Integer> taken = new java.util.HashSet<>();
        for (int i = 0; i < centres.size(); i++) {
            int squad = freeSquad(army, taken);
            if (squad < 0) {
                continue;
            }
            taken.add(squad);
            try {
                GateBatches.Batch b = GateBatches.openAuto(server, leader, army, leader.level(), centres.get(i), settings.get(i),
                        GateBatches.AutoOrder.deploy(null, Set.of(squad)).gated(w::ready).lingering(linger).waiting(JOIN_TIMEOUT + 600), null, jitter);
                window(b.job, centres.get(i).getY(), settings.get(i));
                Part part = new Part(b, squad);
                part.exit = i >= exitFrom;
                w.parts.add(part);
            } catch (IllegalArgumentException no) {
                ModLog.LOG.info("[wave] {} {} 有一批开不了：{}", army.faction(), label, no.getMessage());
            }
        }
        if (w.parts.isEmpty()) return null;
        // 临时编队回到出兵默认（跟随首领）：之前的设置不跟着这一波的兵
        for (Part p : w.parts) army.resetTemporarySquad(p.squad);
        LIVE.add(w);
        ModLog.LOG.info("[wave] {} {}：{} 批门", army.faction(), label, w.parts.size());
        return w;
    }

    /**
     * 门落脚点只认中心高度 ±gateDy 格（贴地）；浮空门认中心到中心 + 悬空高度 + gateDy（反重锤的门不走这里的高度窗口：它就是要开在半空，见 AutoSkills.antiMace）
     */
    public static void window(StrikeJob job, int y, StrikeSettings s) {
        int dy = heightWindow.applyAsInt(6);
        if (s.placement == StrikeSettings.Placement.AIR) {
            job.yMin = y;
            job.yMax = y + s.hoverHeight.drop + dy;
        } else {
            job.yMin = y - dy;
            job.yMax = y + dy;
        }
    }

    /** 空着、没有模板、没有被别的活着的波占着的第 1–26 队（第 27 队是 boss 本人）；没有为 −1 */
    private static int freeSquad(WaveRoster army, Set<Integer> taken) {
        for (int n = 1; n < army.temporarySquadLimit(); n++) {
            if (taken.contains(n) || !army.freeSquad(n)) continue;
            boolean used = false;
            for (GateWave w : LIVE) for (Part p : w.parts) used |= w.army == army && p.squad == n;
            if (!used) return n;
        }
        return -1;
    }

    /** 这一波的门都在关或已关完（出场门跟着一起关，JamatoBoss） */
    public boolean closing() {
        if (!staged) return false;
        for (Part p : parts) if (!p.batch.job.closing && !p.batch.job.finished && !p.batch.kept()) return false;
        return true;
    }

    /** 这一波可以出兵了：生成过，生成的兵全部上线、站稳 SETTLE tick（或等满 JOIN_TIMEOUT） */
    boolean ready() {
        return readyAt >= 0 && WorldState.server() != null && WorldState.server().getTickCount() >= readyAt;
    }

    /** NullStrike.tick 每 tick */
    static void tick(MinecraftServer server) {
        if (LIVE.isEmpty()) return;
        for (GateWave w : List.copyOf(LIVE)) w.step(server);
    }

    /** 出场波的临时编队已设成被动交战 */
    private boolean calmed;

    private void step(MinecraftServer server) {
        int now = server.getTickCount();
        if (!staged) {
            // 全部开完：每一批都开好了（all）或已经结束（一座都没开出来）
            for (Part p : parts) if (!p.batch.job.all && !p.batch.job.finished) return;
            // 门开得不够（高度窗口外的、地形放不下的）：在家附近补开差的几座，半径一次比一次小（作者 11-15：出场要看得到 10 扇门）
            int opened = 0;
            for (Part p : parts) opened += p.batch.job.finished ? 0 : p.batch.job.gateCount();
            if (opened < wantGates && more < MORE && moreGates(server, wantGates - opened)) return;
            stage(server, now);
            return;
        }
        if (readyAt < 0) {
            Set<Integer> squads = new java.util.HashSet<>();
            for (Part p : parts) squads.add(p.squad);
            boolean joined = army.stagedPending(squads) == 0;
            if (joined || now - stagedAt > JOIN_TIMEOUT) {
                readyAt = now + SETTLE;
                if (!joined) ModLog.LOG.warn("[wave] {} {}：兵 {} tick 没上齐，照样出兵", army.faction(), label, JOIN_TIMEOUT);
            }
        }
        // 出场那一波：门关完之前被动交战（只还手、打首领在打的 / 首要目标），门关完回池再按池的姿态动手（作者 11-15 晚「开完门再动手」）
        if (!calmed && "出场".equals(label)) {
            calmed = true;
            for (Part p : parts) army.calmTemporarySquad(p.squad);
        }
        for (Part p : parts) if (GateBatches.of(p.batch.job) != null && !p.batch.kept()) return;
        // 门都关了：临时编队里的兵回各自的池；没穿门的（门开了就被炸掉等）照样回池、下一波还能调，日志按真穿过门的数报（GW1211）
        int held = 0;
        for (Part p : parts) held += army.stillHeld(p.squad);
        for (Part p : parts) army.releaseTemporarySquad(p.squad);
        LIVE.remove(this);
        ModLog.LOG.info("[wave] {} {} 结束：门 {} 座，出兵 {} 名{}", army.faction(), label, gates, sent - held,
                held > 0 ? "（调来的 " + sent + " 名里 " + held + " 名没穿门，回池）" : "");
    }

    /** 补开 n 座：家附近随机一个中心（半径 12 → 8 → 4），贴地、同一套设置；开了返回 true（等它开完再算） */
    private boolean moreGates(MinecraftServer server, int n) {
        ServerPlayer l = server.getPlayerList().getPlayer(leader);
        if (l == null) return false;
        more++;
        int squad = freeSquad(army, Set.of());
        if (squad < 0) return false;
        double r = Math.max(2, 12 - 4 * (more - 1)), a = io.github.noncontextual.playerecho.brain.core.GlobalRng.INSTANCE.nextDouble() * Math.PI * 2;
        BlockPos c = home.offset((int) Math.round(Math.cos(a) * r), 0, (int) Math.round(Math.sin(a) * r));
        StrikeSettings s = StrikeSettings.copy(base);
        s.gates = Math.max(1, n);
        try {
            GateBatches.Batch b = GateBatches.openAuto(server, l, army, l.level(), c, s,
                    GateBatches.AutoOrder.deploy(null, Set.of(squad)).gated(this::ready).lingering(linger).waiting(JOIN_TIMEOUT + 600), null, jitter);
            window(b.job, home.getY(), s);
            parts.add(new Part(b, squad));
            army.resetTemporarySquad(squad);
            ModLog.LOG.info("[wave] {} {}：门只开出 {} 座，在 {} 附近补开 {} 座", army.faction(), label, wantGates - n, c.toShortString(), n);
            return true;
        } catch (IllegalArgumentException no) {
            ModLog.LOG.info("[wave] {} {} 补开不了：{}", army.faction(), label, no.getMessage());
            return false;
        }
    }

    private void stage(MinecraftServer server, int now) {
        List<Part> open = new ArrayList<>();
        for (Part p : parts) {
            if (p.exit) {
                if (p.batch.job.gateCount() > 0 && !p.batch.job.finished) {
                    GateBatches.hold(p.batch);
                    gates += p.batch.job.gateCount();
                    ModLog.LOG.info("[wave] {} {} 出口门 {} 座（中心 {} {} {}）", army.faction(), label, p.batch.job.gateCount(), p.batch.job.x, p.batch.job.y, p.batch.job.z);
                }
                continue;
            }
            if (p.batch.job.gateCount() > 0 && !p.batch.job.finished) open.add(p);
        }
        if (open.isEmpty()) {
            ServerPlayer l = server.getPlayerList().getPlayer(leader);
            if (!fallbackTried && l != null) {
                fallbackTried = true;
                StrikeSettings s = batchSettings(StrikeSettings.Placement.SURFACE, 2);
                s.deploy = StrikeSettings.Deploy.SURGE;
                s.closeOrder = StrikeSettings.CloseOrder.RANDOM;
                int squad = freeSquad(army, Set.of());
                if (squad >= 0) try {
                    GateBatches.Batch b = GateBatches.openAuto(server, l, army, l.level(), l.blockPosition(), s,
                            GateBatches.AutoOrder.deploy(null, Set.of(squad)).gated(this::ready).lingering(linger).waiting(JOIN_TIMEOUT + 600));
                    window(b.job, l.getBlockY(), s);
                    for (Part part : parts) army.releaseTemporarySquad(part.squad);
                    parts.clear();
                    parts.add(new Part(b, squad));
                    army.resetTemporarySquad(squad);
                    ModLog.LOG.warn("[wave] {} {}：一座门都没开出来，改在首领身边开后备门", army.faction(), label);
                    return;
                } catch (IllegalArgumentException no) {
                    ModLog.LOG.info("[wave] {} {} 后备门开不了：{}", army.faction(), label, no.getMessage());
                }
            }
            ModLog.LOG.warn("[wave] {} {}：一座门都没开出来，这一波作罢", army.faction(), label);
            staged = true;
            readyAt = now;
            roster.clear();
            if (nothing != null) nothing.run();
            return;
        }
        var counts = open.stream().map(p -> p.batch.job.gateCount()).toList();
        for (Part p : open) {
            List<Integer> ys = new ArrayList<>();
            for (BlockPos st : p.batch.job.stands()) ys.add(st.getY());
            ModLog.LOG.info("[wave] {} {} 门 y={}（中心 y {}）", army.faction(), label, ys, p.batch.job.y);
        }
        // 只调已经在待命平台上的兵（作者 11-15 试玩：「为啥还是中途生成，卡死我了」——打起来以后一名都不生成；boss 的预备队在召唤时就生成好了）
        var valid = roster.entrySet().stream().filter(e -> e.getValue().equals(army.life(e.getKey())))
                .map(java.util.Map.Entry::getKey).toList();
        int[] shares = shares(valid.size(), counts);
        int cursor = 0;
        for (int i = 0; i < open.size(); i++) {
            Part p = open.get(i);
            gates += p.batch.job.gateCount();
            int end = cursor + shares[i];
            sent += army.pullNamed(p.squad, valid.subList(cursor, end), this::inWave);
            cursor = end;
        }
        // 这一批一名都没调到（份额并给了别的批、预备队空了）：当场关
        for (Part p : open) if (!army.hasMembers(p.squad)) GateBatches.close(p.batch);
        staged = true;
        stagedAt = now;
        ModLog.LOG.info("[wave] {} {}：门开完 {} 座，调来待命的 {} 名", army.faction(), label, gates, sent);
        if (traceReserve.test(army.faction())) ModLog.LOG.info("[boss] 预备队剩 {}", army.standby());
    }

    /** 反重锤：门要开在半空拦人，不受高度窗口限制，也不补开 */
    public void unbounded() {
        for (Part p : parts) {
            p.batch.job.yMin = Integer.MIN_VALUE;
            p.batch.job.yMax = Integer.MAX_VALUE;
        }
        more = MORE;
    }

    /** 这个编队号是不是某个活着的波的临时编队 */
    private boolean inWave(int squad) {
        for (GateWave w : LIVE) for (Part p : w.parts) if (w.army == army && p.squad == squad) return true;
        return false;
    }

    static int[] shares(int count, List<Integer> gates) {
        int sum = gates.stream().mapToInt(Integer::intValue).sum();
        int[] out = new int[gates.size()];
        int left = count;
        for (int i = 0; i < out.length; i++) left -= out[i] = count * gates.get(i) / Math.max(1, sum);
        for (int i = 0; i < left; i++) out[i]++;
        return out;
    }

    /** 一座门、出兵成对（design/army_model.md S6.1）、一齐关；放置方式由配方给 */
    public static StrikeSettings batchSettings(StrikeSettings.Placement placement, int gates) {
        StrikeSettings s = new StrikeSettings();
        s.kind = TargetKind.SELF;
        s.gates = gates;
        s.layers = 1;
        s.interval = 1;
        s.placement = placement;
        s.hoverHeight = StrikeSettings.HoverHeight.LOW;
        s.deploy = StrikeSettings.Deploy.PAIRS;
        s.closeOrder = StrikeSettings.CloseOrder.ALL;
        return s;
    }

}
