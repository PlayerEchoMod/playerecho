package io.github.noncontextual.playerecho.brain.control.route;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * M7 预约（movement_fit_o11 §2.7）：「哪一格 / 哪一段此刻谁占、要等多久」的唯一一张表。搭上去名额（ClimbSlotTable，整张挂在这里）、
 * 桥头（BridgeQueue 的搭路占用）、窄地单列的到达先后（NARROW）、鞘翅 / 珍珠落点（LANDING）、M8 写入的站位（STAND）、入水格（SWIM_ENTRY）、
 * 垫柱列（PILLAR，PillarClaims）、补台面的缝（DECK，LeaderDeck）、首领床位（BED，LeaderBeds）、锤兵飞上高处的落点（LIFT，LiftProbe）、
 * 出水口认领（ExitClaimTable，整张挂在这里：一条认领占站点 / 水格 / 要改的格三格、按到达先后排队）、队友放的块（AllyBlockTable，整张挂在这里：按格记放块人与路编号）、
 * 搜索里的占位罚分的来源（此刻各玩家的脚格 bodies + STAND）。
 * <p>
 * 规则：每名兵每种 Kind 至多一格（换格即放掉旧的）；一格同一时刻一名持有者，持有到 ttl tick 不续即失效；请求没拿到的记为排队者（按兵去重）。
 * expectedWait = 持有者剩余用时 + 排在前面的人数 × 每人用时（SERVICE，初值待录像校准），给选路把等待计入候选 T（§2.7 修订）。
 * 只在服务端主线程写；bodies 快照不可变、经并发表发布，寻路工作线程只读。
 */
public final class Reservations {
    /** PILLAR 的 cell 是列键（PillarClaims.column：x 高 32 位、z 低 32 位），不是 pack 的格；BRIDGE_PLAN 每兵一整条路的格，不走单格持有（planBridge） */
    public enum Kind { BRIDGE_HEAD, NARROW, CLIMB, LANDING, STAND, SWIM_ENTRY, PILLAR, DECK, BED, LIFT, DIG_FACE, BRIDGE_PLAN }

    /**
     * 每名持有者占一份资源的用时（tick）初值：桥头 = 搭完一段走开、落点 = 落地后走出那一格、窄地 = 单列过时前后两人的间隔、名额 = 垫上去一段；
     * 垫柱列同名额、补缝 = 放一块走开、落点（LIFT）同 LANDING；床位 0（睡下后原版 OCCUPIED 管，不排队）
     */
    static final EnumMap<Kind, Integer> SERVICE = new EnumMap<>(Kind.class);

    static {
        SERVICE.put(Kind.BRIDGE_HEAD, 40);
        SERVICE.put(Kind.NARROW, 10);
        SERVICE.put(Kind.CLIMB, 60);
        SERVICE.put(Kind.LANDING, 20);
        SERVICE.put(Kind.STAND, 0);
        SERVICE.put(Kind.SWIM_ENTRY, 20);
        SERVICE.put(Kind.PILLAR, 60);
        SERVICE.put(Kind.DECK, 20);
        SERVICE.put(Kind.BED, 0);
        SERVICE.put(Kind.LIFT, 20);
        SERVICE.put(Kind.DIG_FACE, 20);  // replay_fix_1121 A1
        SERVICE.put(Kind.BRIDGE_PLAN, 0);
    }
    /** 没有格的资源（NARROW 按兵记一趟） */
    public static final long NO_CELL = Long.MIN_VALUE;

    public record Resource(Kind kind, String world, long cell) {
        public static Resource of(Kind kind, String world, int x, int y, int z) {
            return new Resource(kind, world, pack(x, y, z));
        }
    }

    /** 一条占用：aux = 附带格（桥头：搭路人的脚格）；since = 开始持有、tick = 最近续上 */
    public static final class Hold {
        public final UUID owner;
        public final Resource res;
        public final long aux;
        public final long since;
        long tick;
        final int ttl;

        Hold(UUID owner, Resource res, long aux, long since, int ttl) {
            this.owner = owner;
            this.res = res;
            this.aux = aux;
            this.since = this.tick = since;
            this.ttl = ttl;
        }

        public long tick() { return tick; }

        public boolean live(long now) { return now - tick <= ttl; }
    }

    private record Waiter(long tick, int ttl) {}

    private static final Reservations LIVE = new Reservations();

    /** 行为用的那一张（全军级共享，停服 / GameTest reset 按种类清） */
    public static Reservations get() { return LIVE; }

    private final ClimbSlotTable climb = new ClimbSlotTable();
    private final ExitClaimTable exits = new ExitClaimTable();
    private final AllyBlockTable allyBlocks = new AllyBlockTable();
    private final EnumMap<Kind, Map<String, Map<Long, Hold>>> cells = new EnumMap<>(Kind.class);
    private final Map<UUID, EnumMap<Kind, Hold>> owners = new LinkedHashMap<>();
    private final Map<Resource, Map<UUID, Waiter>> waiters = new LinkedHashMap<>();
    private final Map<String, Bodies> bodies = new ConcurrentHashMap<>();
    private record BridgePlan(String world, long[] cells) {}
    private final Map<UUID, BridgePlan> bridgePlans = new LinkedHashMap<>();
    private final Map<String, Map<Long, Set<UUID>>> bridgeCells = new LinkedHashMap<>();

    /** 影子与单测各自 new 一张；行为只用 get() */
    public Reservations() {}

    public ClimbSlotTable climb() { return climb; }

    /** 出水口认领（ExitClaims.TABLE 的本体；清由 ExitClaims.clear） */
    public ExitClaimTable exits() { return exits; }

    /** 队友放的块（AllyBlocks.TABLE 的本体）：记的是世界里的块，不随放块人离场放掉（同改前） */
    public AllyBlockTable allyBlocks() { return allyBlocks; }

    private Map<String, Map<Long, Hold>> cellsOf(Kind k) {
        Map<String, Map<Long, Hold>> m = cells.get(k);
        return m == null ? EMPTY : m;
    }

    private static final Map<String, Map<Long, Hold>> EMPTY = new LinkedHashMap<>();

    // ---------------- reserve / release ----------------

    /** 容量 1：别人持有且未失效 → false 并记为排队者；否则拿到（同一兵同一格重复请求只续 tick，不另记） */
    public boolean reserve(Resource r, UUID owner, long now, int ttl) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("Reservations.reserve");
        Hold h = holder(r, now);
        if (h != null && !h.owner.equals(owner)) {
            waiters.computeIfAbsent(r, k -> new LinkedHashMap<>()).put(owner, new Waiter(now, ttl));
            return false;
        }
        if (h != null) {
            h.tick = now;
            dropWaiter(r, owner);
            return true;
        }
        put(r, owner, NO_CELL, now, ttl);
        return true;
    }

    /** 不看容量直接登记（覆盖这格原来的持有者）：BridgeQueue 原来的 put 语义，调用方先查过附近没有别人 */
    public void claim(Resource r, UUID owner, long aux, long now, int ttl) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("Reservations.claim");
        put(r, owner, aux, now, ttl);
    }

    private void put(Resource r, UUID owner, long aux, long now, int ttl) {
        release(owner, r.kind());
        Hold n = new Hold(owner, r, aux, now, ttl);
        owners.computeIfAbsent(owner, k -> new EnumMap<>(Kind.class)).put(r.kind(), n);
        if (r.cell() != NO_CELL) {
            Hold old = cells.computeIfAbsent(r.kind(), k -> new LinkedHashMap<>()).computeIfAbsent(r.world(), k -> new LinkedHashMap<>()).put(r.cell(), n);
            if (old != null && !old.owner.equals(owner)) {
                EnumMap<Kind, Hold> m = owners.get(old.owner);
                if (m != null && m.get(r.kind()) == old) m.remove(r.kind());
            }
        }
        dropWaiter(r, owner);
    }

    /** 这名兵的这一种全放掉（持有与排队） */
    public void release(UUID owner, Kind kind) {
        MtGuard.check("Reservations.release");
        if (kind == Kind.BRIDGE_PLAN) {
            planBridge(owner, null, null);
            return;
        }
        if (kind == Kind.CLIMB) {
            climb.release(owner);
            return;
        }
        EnumMap<Kind, Hold> m = owners.get(owner);
        Hold h = m == null ? null : m.remove(kind);
        if (m != null && m.isEmpty()) owners.remove(owner);
        if (h != null && h.res.cell() != NO_CELL) {
            Map<Long, Hold> w = cellsOf(kind).get(h.res.world());
            if (w != null && w.get(h.res.cell()) == h) w.remove(h.res.cell());
        }
        for (Iterator<Map.Entry<Resource, Map<UUID, Waiter>>> it = waiters.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Resource, Map<UUID, Waiter>> e = it.next();
            if (e.getKey().kind() != kind) continue;
            e.getValue().remove(owner);
            if (e.getValue().isEmpty()) it.remove();
        }
    }

    /** 阵亡 / 下线 / 解散：全部种类一起放（含搭上去名额、出水口认领） */
    public void release(UUID owner) {
        for (Kind k : Kind.values()) release(owner, k);
        exits.release(owner);
    }

    /** 这份资源现在的持有者（不论是谁）放掉：LeaderDeck 封格时连认领一起撤 */
    public void free(Resource r, long now) {
        Hold h = holder(r, now);
        if (h != null) release(h.owner, r.kind());
    }

    /** 按种类清（停服、GameTest reset；各旧入口原来清的范围不变） */
    public void clear(Kind... kinds) {
        MtGuard.check("Reservations.clear");
        for (Kind k : kinds) {
            if (k == Kind.CLIMB) climb.clear();
            if (k == Kind.BRIDGE_PLAN) {
                bridgePlans.clear();
                bridgeCells.clear();
            }
            cells.remove(k);
            for (Iterator<EnumMap<Kind, Hold>> it = owners.values().iterator(); it.hasNext(); ) {
                EnumMap<Kind, Hold> m = it.next();
                m.remove(k);
                if (m.isEmpty()) it.remove();
            }
            waiters.keySet().removeIf(r -> r.kind() == k);
        }
    }

    public void clearAll() {
        clear(Kind.values());
        exits.clear();
        allyBlocks.clear();
        bodies.clear();
    }

    private void dropWaiter(Resource r, UUID owner) {
        Map<UUID, Waiter> q = waiters.get(r);
        if (q == null) return;
        q.remove(owner);
        if (q.isEmpty()) waiters.remove(r);
    }

    // ---------------- 查询 ----------------

    /** 这份资源此刻的持有者（失效的顺手移除）；没有为 null */
    public Hold holder(Resource r, long now) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("Reservations.holder");
        if (r.cell() == NO_CELL) return null;
        Map<Long, Hold> w = cellsOf(r.kind()).get(r.world());
        Hold h = w == null ? null : w.get(r.cell());
        if (h != null && !h.live(now)) {
            release(h.owner, r.kind());
            return null;
        }
        return h;
    }

    /** 这名兵这一种的持有（失效为 null） */
    public Hold holdOf(UUID owner, Kind kind, long now) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("Reservations.holdOf");
        EnumMap<Kind, Hold> m = owners.get(owner);
        Hold h = m == null ? null : m.get(kind);
        if (h != null && !h.live(now)) {
            release(owner, kind);
            return null;
        }
        return h;
    }

    /** 这一格此刻被谁占：kinds 里任一种的持有者（不含 self）；都没有为 null */
    public UUID occupiedBy(String world, int x, int y, int z, UUID self, long now, Kind... kinds) {
        long c = pack(x, y, z);
        for (Kind k : kinds) {
            Hold h = holder(new Resource(k, world, c), now);
            if (h != null && !h.owner.equals(self)) return h.owner;
        }
        return null;
    }

    /** 这一种、这个世界里第一条满足 test 的有效占用（顺手移除失效的）；桥头按 1 格邻域找用这个 */
    public Hold first(Kind kind, String world, long now, Predicate<Hold> test) {
        MtGuard.check("Reservations.first");
        Map<Long, Hold> w = cellsOf(kind).get(world);
        if (w == null) return null;
        List<Hold> stale = null;
        Hold hit = null;
        for (Hold h : w.values()) {
            if (!h.live(now)) {
                if (stale == null) stale = new ArrayList<>();
                stale.add(h);
                continue;
            }
            if (test.test(h)) {
                hit = h;
                break;
            }
        }
        if (stale != null) for (Hold h : stale) release(h.owner, kind);
        return hit;
    }

    /** 别的兵持有的这一种的格（这个世界、有效的） */
    public java.util.Set<Long> heldByOthers(Kind kind, String world, UUID self, long now) {
        java.util.Set<Long> out = new java.util.LinkedHashSet<>();
        Map<Long, Hold> w = cellsOf(kind).get(world);
        if (w == null) return out;
        List<Hold> stale = new ArrayList<>();
        for (Hold h : w.values()) {
            if (!h.live(now)) stale.add(h);
            else if (!h.owner.equals(self)) out.add(h.res.cell());
        }
        for (Hold h : stale) release(h.owner, kind);
        return out;
    }

    // ---------------- 搭路计划格（BF1129 #2） ----------------

    /** 这名兵换了在跑的路（按事件）：整条路计划要放的桥格替换旧的一份；cells 为 null / 空 = 没有搭路，放掉 */
    public void planBridge(UUID owner, String world, long[] cells) {
        MtGuard.check("Reservations.planBridge");
        long time = Prof.t0();
        try {
            BridgePlan old = bridgePlans.remove(owner);
            if (old != null) {
                var previous = bridgeCells.get(old.world());
                if (previous != null) {
                    for (long c : old.cells()) {
                        var publishers = previous.get(c);
                        if (publishers != null && publishers.remove(owner) && publishers.isEmpty()) previous.remove(c);
                    }
                    if (previous.isEmpty()) bridgeCells.remove(old.world());
                }
            }
            if (world == null || cells == null || cells.length == 0) return;
            bridgePlans.put(owner, new BridgePlan(world, cells.clone()));
            var index = bridgeCells.computeIfAbsent(world, k -> new LinkedHashMap<>());
            for (long c : cells) index.computeIfAbsent(c, k -> new LinkedHashSet<>()).add(owner);
        } finally {
            Prof.lap("nav:bridgePlanPublish", time);
        }
    }

    /** 这个世界里有没有别人登记的搭路格（没有就不用逐格查） */
    public boolean anyBridgePlan(String world) {
        return bridgeCells.containsKey(world);
    }

    /** 这一格在别的兵（不含 self）计划要搭的桥上 */
    public boolean bridgePlannedByOther(String world, int x, int y, int z, UUID self) {
        var w = bridgeCells.get(world);
        var publishers = w == null ? null : w.get(pack(x, y, z));
        return publishers != null && (publishers.size() > 1 || !publishers.contains(self));
    }

    // ---------------- 窄地一趟（NARROW：按兵、不按格） ----------------

    /** 这名兵这一 tick 在窄地上：返回它这一趟上窄地的 tick（两次之间断开超过 ttl 或换了世界就重新排） */
    public long passage(String world, UUID me, long now, int ttl) {
        Hold h = holdOf(me, Kind.NARROW, now);
        if (h == null || !h.res.world().equals(world)) {
            put(new Resource(Kind.NARROW, world, NO_CELL), me, NO_CELL, now, ttl);
            h = owners.get(me).get(Kind.NARROW);
        }
        h.tick = now;
        return h.since;
    }

    /** 别人这一趟上窄地的 tick；不在窄地上为 Long.MAX_VALUE */
    public long passageOf(String world, UUID id, long now) {
        EnumMap<Kind, Hold> m = owners.get(id);
        Hold h = m == null ? null : m.get(Kind.NARROW);
        return h == null || !h.res.world().equals(world) || !h.live(now) ? Long.MAX_VALUE : h.since;
    }

    // ---------------- 要等多久 ----------------

    /**
     * 预计要等多久（tick）才轮到：没人持有、没人排队为 0；否则 = 持有者剩余用时（至少 SERVICE / 4）+ 排在前面的人数 × SERVICE。
     * 问的人自己在队里时只数排在他前面的；搭上去名额按那一处的持有 / 排队 / 名额数算（ClimbSlotTable.expectedWait）
     */
    public double expectedWait(Resource r, long now) {
        return expectedWait(r, null, now);
    }

    public double expectedWait(Resource r, UUID asker, long now) {
        if (r.kind() == Kind.CLIMB)
            return climb.expectedWait(r.world(), unpackX(r.cell()), unpackY(r.cell()), unpackZ(r.cell()), asker, SERVICE.get(Kind.CLIMB), (int) now);
        int s = SERVICE.get(r.kind());
        Hold h = holder(r, now);
        if (h != null && h.owner.equals(asker)) return 0;
        double wait = h == null ? 0 : Math.max(s / 4.0, s - (now - h.since));
        Map<UUID, Waiter> q = waiters.get(r);
        if (q != null) {
            int ahead = 0;
            for (Iterator<Map.Entry<UUID, Waiter>> it = q.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<UUID, Waiter> e = it.next();
                if (now - e.getValue().tick() > e.getValue().ttl()) {
                    it.remove();
                    continue;
                }
                if (e.getKey().equals(asker)) break;
                ahead++;
            }
            if (q.isEmpty()) waiters.remove(r);
            if (h == null && ahead > 0) wait = Math.max(s / 4.0, 0);
            wait += ahead * s;
        }
        return wait;
    }

    /** 排队人数（单测 / 日志） */
    public int waiting(Resource r) {
        Map<UUID, Waiter> q = waiters.get(r);
        return q == null ? 0 : q.size();
    }

    // ---------------- 此刻各玩家的脚格（搜索的占位罚分来源） ----------------

    public record Body(UUID id, double x, double y, double z) {
        public int feetY() { return (int) Math.floor(y + 0.01); }
    }

    /** 一个世界一 tick 的快照：按列索引；不可变 */
    public static final class Bodies {
        public final long tick;
        private final Map<Long, Body[]> byColumn = new LinkedHashMap<>();

        Bodies(long tick, List<Body> all) {
            this.tick = tick;
            Map<Long, List<Body>> m = new LinkedHashMap<>();
            for (Body b : all) m.computeIfAbsent(column((int) Math.floor(b.x()), (int) Math.floor(b.z())), k -> new ArrayList<>(2)).add(b);
            for (Map.Entry<Long, List<Body>> e : m.entrySet()) byColumn.put(e.getKey(), e.getValue().toArray(new Body[0]));
        }

        /** (x, z) 列上、脚高与 y 相差 ≤ dy、离 (cx, cy, cz) 平方距离 ≤ r2、不是 self 的第一名 */
        public Body at(int x, int y, int z, int dy, UUID self, double cx, double cy, double cz, double r2) {
            Body[] l = byColumn.get(column(x, z));
            if (l == null) return null;
            for (Body b : l) {
                if (b.id().equals(self) || Math.abs(b.feetY() - y) > dy) continue;
                double dx = b.x() - cx, ddy = b.y() - cy, dz = b.z() - cz;
                if (dx * dx + ddy * ddy + dz * dz <= r2) return b;
            }
            return null;
        }
    }

    /** 主线程每 tick 至多一次：发布这个世界此刻的玩家脚格（旁观者不算由调用方滤） */
    public Bodies publishBodies(String world, long tick, List<Body> all) {
        Bodies b = new Bodies(tick, all);
        bodies.put(world, b);
        return b;
    }

    /** 最近一次发布的快照；没有为 null */
    public Bodies bodies(String world) {
        return bodies.get(world);
    }

    // ---------------- 坐标 ----------------

    public static long pack(int x, int y, int z) { return io.github.noncontextual.playerecho.brain.core.CellKey.pack(x, y, z); }

    public static int unpackX(long p) { return io.github.noncontextual.playerecho.brain.core.CellKey.unpackX(p); }

    public static int unpackY(long p) { return io.github.noncontextual.playerecho.brain.core.CellKey.unpackY(p); }

    public static int unpackZ(long p) { return io.github.noncontextual.playerecho.brain.core.CellKey.unpackZ(p); }

    private static long column(int x, int z) {
        return io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z);
    }
}
