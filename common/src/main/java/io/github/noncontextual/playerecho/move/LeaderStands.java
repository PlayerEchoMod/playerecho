package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.control.nav.ClimbGeometry;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.StandCells;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 跟随站格的宿主（docs/design/stand_cells.md）：每名首领、每个世界一份 StandCells，所有跟着它的兵来要自己的格。
 * PlayerEcho.tick 在兵决策之前（首领足迹记完之后）按事件重算：首领换了站定点、首领在行军时踩进了新格、或满 REBUILD tick（方块变了）；
 * 有新兵来要格时只重新分（不重漫水）。不是每兵每 tick：漫水 ≤ HoldCells.MAX_CELLS 格、每格一次落点检查，分配 O(格 × 兵)。
 * -Dplayerecho.standCells=false 关（回到每兵一个连续站位点：首领站定点 + 每兵方位 + 半径）
 */
public final class LeaderStands {
    private LeaderStands() {}

    // 11-15 合并后全套对照：开着时比关着多约 15 条回归（寻路基础、问候、号令、封墙返回等），环形场景跟上人数减半、300 兵耗时 +25–55% 未剖析；
    // 先默认关，-Dplayerecho.standCells=true 打开（判它的场景 ac_stand_cells_* 要带这个开关跑）
    public static boolean ON = "true".equals(SwitchRegistry.property("playerecho.standCells"));
    /** 站定时多久重漫一次水（台面在长、有人放 / 挖方块）；行军时首领每踩进新格就重算，最多隔 MARCH_REBUILD tick */
    static final int REBUILD = 20, MARCH_REBUILD = 10;
    /** 这么多 tick 没来要格的兵算走了；整张表这么多 tick 没人要就扔 */
    static final int ASK_KEEP = 60, FORGET = 200;
    /** 行军带取最近多少个足迹点（至少 TRAIL_MIN，人多按 2 × 人数） */
    static final int TRAIL_MIN = 64;
    /** 首领站在平台上（站定格连着的可站格至少这么多）才给搭出去的格（同原来 AC-HOME-3 的 ClimbGeometry.platformAround 3 圈 ≥ 9） */
    static final int BUILD_PLATFORM = 9;
    /**
     * 首领在这个站定点站满这么多 tick 才给搭出去的格（AI 助手代定）：搭个落脚的地方是为了待一阵，不是首领停一下就往台外搭——11-15 AC-EDGE-2（首领每 300 tick 换一个角）
     * 偏好远的兵每换一角就往外搭一次，台沿上潜着放块，没习惯的兵在台沿潜行 0.21–0.36（线 ≤ 0.20，关掉搭出去 0.00）
     */
    static final int BUILD_AFTER = 300;

    /** 诊断计数（GameTest 读）：重漫水 / 只重分的次数 */
    static int rebuilds, reassigns, assigns;
    /** 诊断：分配本身累计用时（纳秒，GameTest 读，看 300 兵时一次分配多贵） */
    static long assignNanos;

    private static final class Entry {
        final StandCells cells = new StandCells();
        final Map<UUID, StandCells.Member> asks = new LinkedHashMap<>();
        final Map<UUID, Integer> askedAt = new HashMap<>();
        String world;
        int lastAsk, builtAt = Integer.MIN_VALUE / 2, settledAt;
        boolean dirty, march;
        /** 首领在走还是站定、站定点（StandCells.Motion：小范围走动不换站定点，走出偏好距离才进行军） */
        final StandCells.Motion motion = new StandCells.Motion();
        long settle = Long.MIN_VALUE, trailSeen = -1;
        List<StandCells.Cand> field = List.of(), queue = List.of();
        /** 漫水时首领的列；按圈数缓存的「圈内站格数」（重漫水时清） */
        int lx, lz;
        final Map<Integer, Integer> near = new HashMap<>();
    }

    private static final Map<UUID, Entry> BY = new HashMap<>();
    private static final int[][] N4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static long col(int x, int z) {
        return io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z);
    }

    /**
     * 兵来要自己的格（每 tick 在命令层之前）：登记成这名首领的跟随者，返回上一次分到的格；没分到、首领不在为 null。
     * 不在首领那个世界的兵不登记（已登记的除名、格空出来）：它的坐标是另一个世界的，不能和在场的兵抢格，也不算进「站不下」。
     * pref = 习惯的离首领偏好距离（只决定挑哪一格，不是连续坐标）；builds = 带方块且许改地形（台沿外的搭出去格只给它）
     */
    public static StandCells.Slot cell(MinecraftServer server, UUID leader, String world, ServerPlayer p, double pref, boolean builds) {
        Entry e = BY.computeIfAbsent(leader, k -> new Entry());
        int now = server.getTickCount();
        e.lastAsk = now;
        UUID id = p.getUUID();
        if (e.world == null && ON) {
            // 这名首领的表第一次有人要：当场漫一次水（不等下一 tick 的 tick()），第一个来的兵这一 tick 就有格
            ServerPlayer lp = server.getPlayerList().getPlayer(leader);
            if (lp != null && lp.isAlive()) update(server, e, lp, now);
        }
        if (!world.equals(e.world)) {
            if (e.askedAt.remove(id) != null) {
                e.asks.remove(id);
                e.cells.leave(id);
                Goals.freeStand(id);
                e.dirty = true;
            }
            return null;
        }
        boolean fresh = !e.askedAt.containsKey(id);
        e.askedAt.put(id, now);
        StandCells.Member m = new StandCells.Member(id, p.getX(), p.getY(), p.getZ(), pref, builds);
        e.asks.put(id, m);
        if (!fresh) return e.cells.of(id);
        // 刚来：当场插进现有的表（行军时等下一次分配，最多 MARCH_REBUILD tick），下一次整表分配照常
        e.dirty = true;
        StandCells.Slot got = ON && !e.march ? e.cells.join(now, e.field, e.queue, m) : null;
        if (got != null) Goals.holdStand(id, e.world, got.x(), got.y(), got.z(), now);
        return got;
    }

    /**
     * 分配结果写入 M7 预约表的 STAND（M8 → M7，movement_fit_o11 §2.7）：每次整表分配之后按这名首领的跟随者写一遍，O(人数)，和分配本身同一节奏（不是每兵每 tick）
     */
    private static void publish(Entry e, int now) {
        for (UUID id : e.asks.keySet()) {
            StandCells.Slot s = e.cells.of(id);
            if (s == null) Goals.freeStand(id);
            else Goals.holdStand(id, e.world, s.x(), s.y(), s.z(), now);
        }
    }

    /** 这名兵的格离最近的别人的格多远（StandCells.gap）；没有为 NaN */
    public static double gap(UUID leader, UUID soldier) {
        Entry e = BY.get(leader);
        return e == null ? Double.NaN : e.cells.gap(soldier);
    }

    /** 兵判自己的格到不了（命令层：长时间没进展 / 寻路放弃）：封掉这一格，下一 tick 重分 */
    public static void unreachable(UUID leader, UUID soldier, long now) {
        Entry e = BY.get(leader);
        if (e == null) return;
        e.cells.unreachable(soldier, now);
        e.dirty = true;
    }

    /**
     * 这名首领身边站不下：首领 rings 圈（切比雪夫）以内过落点检查的站格比跟着它的兵少，或者有兵排到了足迹上 / 没分到格。LeaderDeck 据此往外拓台面
     *（取代它自己数「rings 圈内能站的格」：台沿上能站但会摔的格不算站得下）
     */
    /**
     * 「站不下」由站格表回答（LeaderDeck）：开关开着、有跟着它的兵来要过格、首领身边至少有一格人人能站的安全格（站在台面上）。
     * 首领站在窄路 / 柱顶上（身边一格安全格都没有）时由 LeaderDeck 照旧自己数——那里拓不拓、往哪拓归搭路那一套（11-15 AC-ROAD-BOUNDARY：
     * 首领传到 1 格宽的路头上，兵分不到格就被派去补台面，花了方块）
     */
    static boolean tracks(UUID leader) {
        Entry e = BY.get(leader);
        if (!ON || e == null || e.asks.isEmpty()) return false;
        for (StandCells.Cand c : e.field) if (c.safe()) return true;
        return false;
    }

    static boolean shortOfRoom(UUID leader, int rings) {
        Entry e = BY.get(leader);
        if (e == null || e.march) return false;
        if (e.cells.shortOfRoom()) return true;
        Integer n = e.near.get(rings);
        if (n == null) {
            n = 0;
            for (StandCells.Cand c : e.field) if (!c.build() && Math.max(Math.abs(c.x() - e.lx), Math.abs(c.z() - e.lz)) <= rings) n++;
            e.near.put(rings, n);
        }
        return n < e.asks.size();
    }

    /** 诊断：这名首领上一次分配的 {站格数, 排队格数, 没分到的兵数}、间距档 */
    public static String stats(UUID leader) {
        Entry e = BY.get(leader);
        if (e == null) return "-";
        return (e.march ? "march" : "settled") + " field=" + e.cells.fieldSlots() + " queue=" + e.cells.queueSlots() + " none=" + e.cells.unplaced()
                + " spacing=" + e.cells.spacing() + " cands=" + e.field.size() + "/" + e.queue.size() + " bans=" + e.cells.bansGiven() + " cellless=" + e.cells.celllessNow()
                + " members=" + e.asks.size() + " kept=" + e.cells.keptLast() + " scans=" + e.cells.scans() + " builders=" + e.cells.builders() + " tight=" + e.cells.tight()
                + String.format(java.util.Locale.ROOT, " assign=%d/%.2fms", assigns, assigns == 0 ? 0 : assignNanos / 1e6 / assigns);
    }

    public static void clear() {
        for (Entry e : BY.values()) for (UUID id : e.asks.keySet()) Goals.freeStand(id);
        BY.clear();
    }

    public static void tick(MinecraftServer server) {
        if (!ON || BY.isEmpty()) return;
        long t0 = Prof.t0();
        int now = server.getTickCount();
        for (Iterator<Map.Entry<UUID, Entry>> it = BY.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Entry> en = it.next();
            Entry e = en.getValue();
            if (now - e.lastAsk > FORGET) {
                for (UUID id : e.asks.keySet()) Goals.freeStand(id);
                it.remove();
                continue;
            }
            for (Iterator<Map.Entry<UUID, Integer>> a = e.askedAt.entrySet().iterator(); a.hasNext(); ) {
                Map.Entry<UUID, Integer> x = a.next();
                if (now - x.getValue() <= ASK_KEEP) continue;
                a.remove();
                e.asks.remove(x.getKey());
                e.cells.leave(x.getKey());
                Goals.freeStand(x.getKey());
            }
            ServerPlayer leader = server.getPlayerList().getPlayer(en.getKey());
            if (leader == null || !leader.isAlive()) continue;
            update(server, e, leader, now);
        }
        Prof.lap("nav:standCells", t0);
    }

    private static void update(MinecraftServer server, Entry e, ServerPlayer leader, int now) {
        String w = WorldScope.id(leader);
        if (!w.equals(e.world)) {
            e.world = w;
            e.motion.reset();
            e.settle = Long.MIN_VALUE;
            e.field = e.queue = List.of();
            // 上一个世界的兵各自下一次来要格时除名（cell）；这里先清掉旧表的格，免得新世界的第一次分配按旧坐标留格
            for (UUID id : e.asks.keySet()) e.cells.leave(id);
            e.dirty = true;
        }
        boolean footed = leader.onGround() || LeaderFooting.settled(leader, now);
        int floor = Mth.floor(LeaderFooting.footY(leader, now) + 0.01);
        e.motion.step(leader.getX(), leader.getZ(), floor, footed);
        boolean march = e.motion.march();
        LeaderTrail trail = LeaderTrails.of(server, leader.getUUID());
        boolean rebuild = march != e.march || e.motion.settle() != e.settle || now - e.builtAt >= (march ? MARCH_REBUILD : REBUILD);
        if (march && trail != null && trail.newest() != e.trailSeen) rebuild = true;
        if (!rebuild && !e.dirty) return;
        List<StandCells.Member> members = new ArrayList<>(e.asks.values());
        boolean resettled = !march && e.motion.settle() != e.settle;
        if (rebuild) {
            e.march = march;
            if (e.motion.settle() != e.settle || march) e.settledAt = now;
            e.settle = e.motion.settle();
            e.builtAt = now;
            e.trailSeen = trail == null ? -1 : trail.newest();
            build(e, leader, trail, members.size(), now - e.settledAt >= BUILD_AFTER);
            rebuilds++;
        } else {
            reassigns++;
        }
        e.dirty = false;
        long t0 = System.nanoTime();
        e.cells.assign(now, e.march, resettled, e.field, e.queue, members);
        assignNanos += System.nanoTime() - t0;
        publish(e, now);
        assigns++;
    }

    /** 漫水：行军 = 足迹带；站定 = 站定格周围过落点检查的格 + 排队用的足迹格（首领脚下那一列都不给） */
    private static void build(Entry e, ServerPlayer leader, LeaderTrail trail, int n, boolean stay) {
        McBlockGrid g = new McBlockGrid(leader, pos -> false, false);
        e.lx = leader.getBlockX();
        e.lz = leader.getBlockZ();
        e.near.clear();
        int maxFall = NullTuning.get().nav.maxFall();
        int lx = leader.getBlockX(), lz = leader.getBlockZ();
        double px = leader.getX(), pz = leader.getZ();
        List<Long> pts = new ArrayList<>();
        java.util.Set<Long> had = new java.util.HashSet<>();
        if (trail != null && trail.newest() >= 0) {
            int want = Math.max(TRAIL_MIN, 2 * n);
            for (long s = trail.newest(); s >= trail.segmentStart() && pts.size() < want; s--) {
                long c = trail.cell(s);
                // 首领脚边 1.5 格内的足迹点不排人（贴着首领）
                if (Math.hypot(Moves.unpackX(c) + 0.5 - px, Moves.unpackZ(c) + 0.5 - pz) < 1.5) continue;
                if (had.add(c)) pts.add(c);
            }
        }
        long[] seeds = new long[pts.size()];
        double[] keys = new double[pts.size()];
        for (int i = 0; i < seeds.length; i++) {
            seeds[i] = pts.get(i);
            keys[i] = i;
        }
        List<StandCells.Cand> out = new ArrayList<>();
        if (e.march) {
            // 首领朝哪走：首领减去第 4 个足迹点（离首领 1.5 格外的那些）
            double hx = seeds.length == 0 ? 0 : px - (Moves.unpackX(seeds[Math.min(3, seeds.length - 1)]) + 0.5), hz = seeds.length == 0 ? 0 : pz - (Moves.unpackZ(seeds[Math.min(3, seeds.length - 1)]) + 0.5);
            for (StandCells.Cand c : StandCells.behind(g.readOnly(() -> StandCells.flood(g, seeds, keys, 0, StandCells.LATERAL, px, pz,
                    io.github.noncontextual.playerecho.brain.control.nav.HoldCells.MAX_CELLS, (x, f, z) -> true)), px, pz, hx, hz))
                if (c.safe() && Math.hypot(c.x() + 0.5 - px, c.z() + 0.5 - pz) >= 1.5) out.add(c);
            // 足迹带站不下（1 格宽的路）：排在后面的人在足迹起头那一片等（从最老的足迹点漫水，只收过落点检查的格），不往路上挤
            if (out.size() < n && seeds.length > 0) {
                java.util.Set<Long> cols = new java.util.HashSet<>();
                for (StandCells.Cand c : out) cols.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(c.x(), c.z()));
                long tail = seeds[seeds.length - 1];
                double base = keys[keys.length - 1] + StandCells.LATERAL + 1;
                int tx = Moves.unpackX(tail), tz = Moves.unpackZ(tail);
                for (StandCells.Cand c : g.readOnly(() -> StandCells.flood(g, new long[]{tail}, new double[]{0}, StandCells.RADIUS, -1, tx + 0.5, tz + 0.5,
                        io.github.noncontextual.playerecho.brain.control.nav.HoldCells.MAX_CELLS, (x, f, z) -> NavGeometry.safeSpot(g, x + 0.5, f, z + 0.5))))
                    if (c.safe() && cols.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(c.x(), c.z())) && Math.hypot(c.x() + 0.5 - px, c.z() + 0.5 - pz) >= 1.5)
                        out.add(new StandCells.Cand(c.x(), c.y(), c.z(), base + c.key(), true));
            }
            e.field = out;
            e.queue = List.of();
            return;
        }
        long s = e.settle;
        if (s == Long.MIN_VALUE) {
            e.field = e.queue = List.of();
            return;
        }
        int sx = Moves.unpackX(s), sy = Moves.unpackY(s), sz = Moves.unpackZ(s);
        List<StandCells.Cand> all = g.readOnly(() -> {
            int feet = StandCells.feet(g, sx + 0.5, sy, sz + 0.5, maxFall);
            if (feet == Integer.MIN_VALUE) return List.<StandCells.Cand>of();
            return StandCells.flood(g, new long[]{Moves.pack(sx, feet, sz)}, new double[]{0}, StandCells.RADIUS, -1, sx + 0.5, sz + 0.5,
                    io.github.noncontextual.playerecho.brain.control.nav.HoldCells.MAX_CELLS, (x, f, z) -> NavGeometry.safeSpot(g, x + 0.5, f, z + 0.5));
        });
        // 首领站的那一列不给。会摔的台沿（EDGE）和台沿外放一块就能站的空格只给会搭的兵（BUILD，作者 10-30「士兵想站出去它就得搭方块」：
        // 偏好距离在台面以外、带着方块的兵按偏好挑到这里，自己搭出去站；不会搭的兵只拿过落点检查的格）。只在首领站在平台上时给（相连可站格 ≥ BUILD_PLATFORM，
        // 同原来 AC-HOME-3 的 platform 条件）：柱顶、窄桥上往外搭由「往上搭」那一套管
        boolean platform = all.size() >= BUILD_PLATFORM;
        out.addAll(g.readOnly(() -> {
            List<StandCells.Cand> got = new ArrayList<>();
            java.util.Set<Long> cols = new java.util.HashSet<>(), safe = new java.util.HashSet<>(), near = new java.util.HashSet<>();
            for (StandCells.Cand c : all) {
                cols.add(col(c.x(), c.z()));
                if (c.safe()) safe.add(col(c.x(), c.z()));
            }
            for (StandCells.Cand c : all) {
                if (c.x() == lx && c.z() == lz) continue;
                if (c.safe()) {
                    got.add(c);
                    near.add(col(c.x(), c.z()));
                } else if (platform && NavGeometry.rimSpot(g, c.x() + 0.5, c.y(), c.z() + 0.5)) {
                    got.add(new StandCells.Cand(c.x(), c.y(), c.z(), c.key(), false, true, true));
                    // 贴着安全台面的台沿：它外面一格算台面外（窄桥、长台沿伸出去的部分不算，不往桥两边搭）
                    for (int[] d : N4) if (safe.contains(col(c.x() + d[0], c.z() + d[1]))) near.add(col(c.x(), c.z()));
                }
            }
            if (platform && stay) for (StandCells.Cand c : all) {
                if (!near.contains(col(c.x(), c.z()))) continue;
                for (int[] d : N4) {
                    int nx = c.x() + d[0], nz = c.z() + d[1];
                    if (Math.hypot(nx - sx, nz - sz) > StandCells.RADIUS || !cols.add(col(nx, nz))) continue;
                    if (ClimbGeometry.buildCell(g, nx + 0.5, c.y(), nz + 0.5) != null)
                        got.add(new StandCells.Cand(nx, c.y(), nz, Math.hypot(nx - sx, nz - sz), false, true));
                }
            }
            return got;
        }));
        out.sort(java.util.Comparator.comparingDouble(StandCells.Cand::key));
        e.field = out;
        // 排队：首领走过的足迹（最新一段，从近到远），路是首领走过的，边上也给；危险格不给
        List<StandCells.Cand> q = new ArrayList<>();
        if (seeds.length > 0) for (StandCells.Cand c : g.readOnly(() -> StandCells.flood(g, seeds, keys, 0, 0, px, pz,
                io.github.noncontextual.playerecho.brain.control.nav.HoldCells.MAX_CELLS, (x, f, z) -> true)))
            if (c.safe() && !(c.x() == lx && c.z() == lz)) q.add(c);
        e.queue = q;
    }
}
