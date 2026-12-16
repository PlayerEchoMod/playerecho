package io.github.noncontextual.playerecho.brain.control.route.coarse;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.WeakHashMap;

/**
 * M4 粗路线（docs/design/movement_fit_o11.md §2.4、§2.5、§2.7）：大范围往哪边走。
 * 在 {@link CoarseGrid} 的带节点上做 A*，只走可通行的带（W5-0：挖还是绕由宿主比价、细层去挖，粗层不规划改地形）；边代价 = 两代表格直线距离（格），
 * 启发 = 到终点代表格的直线距离、不放大（§1.2 Baritone 对照）；对外的 walkCost 与路标累计 g 折成 tick（× Moves.SPRINT）。
 * 结果按（军、终点节点）缓存（每军 LRU，RouteParams.COARSE_ARMY_LRU），同军起点在主干路附近的兵直接接上同一条（§2.4）；一军同一终点同一片区同时只有一个搜索，
 * 一军同时在算的搜索 ≤ COARSE_ARMY_SEARCHES；按调用分片，每次调用与每 tick 合计都有工作量预算，没跑完返回 PENDING，下次接着跑。
 * 展开上限分级（COARSE_NODES）：撞上限 = UNEVALUATED，COARSE_RETRY tick 后升一级接着算；最后一级仍撞 = GIVE_UP（粗层不参与这个终点）。
 * report(FAILED)：这一军把那一段粗边记成走不通一段时间，丢掉经过它的缓存路线，下次 plan 换路（§2.5「失败上交」）。
 */
public final class CoarseRoute {
    /** seg：这一路标属于路线上第几段主干路（§2.4，按整条路线从头每 TRUNK_LEN 格切一段；同一路线上各兵切法相同，主干路缓存按段共享）；g：从路线起点到这里的累计步行 tick */
    public record Waypoint(int x, int y, int z, long node, int seg, double g) {}

    /** W5-0：一条可通行的粗路线；walkCost = 第一个路标到最后一个的步行 tick（兵中途接上时从接上的那个路标起算） */
    public record Result(double walkCost, List<Waypoint> waypoints) {
        public static Result of(List<Waypoint> w) {
            return new Result(w.isEmpty() ? 0 : w.get(w.size() - 1).g() - w.get(0).g(), w);
        }
    }

    /** 一段主干路沿粗路线的最大长度（格）：细搜索盒（起点 ±SEGMENT 40 再 ±24）够得着 */
    public static final double TRUNK_LEN = 28;

    /** 一段粗边：从节点 from 到节点 to */
    public record Segment(long from, long to) {}

    public enum Outcome { FAILED }

    /**
     * READY：有路；PENDING：在算；QUEUED：这一军在算的已满、没起；NONE：搜尽无路（或起点 / 终点不在任何带上）；
     * UNEVALUATED：撞上这一级展开上限，等重试（未评估 ≠ 不可行，§2.7 复审第 6 条）；GIVE_UP：最后一级仍撞上限，粗层不参与这个终点
     */
    public enum Status { READY, PENDING, QUEUED, NONE, UNEVALUATED, GIVE_UP }

    /** 为什么到不了（交给 M0 unreachable(goal, reason, since)，§2.7 修订第 6 条）：起点 / 终点不在任何带上，或粗网格上搜尽了也没路 */
    public enum Reason { NO_START, NO_GOAL, NO_ROUTE }

    /** NONE 时 reason / since（这一军对这一终点第一次判到不了的 tick，连续判没路期间不变）；UNEVALUATED / GIVE_UP 的 since = 这次搜索起算的 tick；result 只在 READY 时有 */
    public record Plan(Status status, Result result, Reason reason, int since) {
        static final Plan PENDING = new Plan(Status.PENDING, null, null, 0), QUEUED = new Plan(Status.QUEUED, null, null, 0);

        static Plan of(Status s, Reason r, int since) {
            return new Plan(s, null, r, since);
        }

        static Plan none(Reason r, int since) {
            return of(Status.NONE, r, since);
        }

        static Plan ready(List<Waypoint> w) {
            return new Plan(Status.READY, Result.of(w), null, 0);
        }

        public List<Waypoint> waypoints() {
            return result == null ? List.of() : result.waypoints();
        }
    }

    /**
     * margin：搜索范围 = 起终点外包框 ± margin 格；callWork / tickWork：一次调用 / 一 tick 合计的工作量（展开 1 个节点记 1，新建 1 个盒子记 BOX_WORK；
     * 按量不按墙钟，同种子两遍结果相同，determinism.md §5）；routeTtl：缓存路线多久后重算；badTtl：报告走不通的段多久内不用；
     * reuse：起点离缓存路线上某个路标多近算接得上。展开上限分级、重试、限额、LRU 在 RouteParams.COARSE_*
     */
    public record Params(int margin, int callWork, int tickWork, int routeTtl, int badTtl, double reuse, int maxBoxes) {
        public static final Params DEFAULT = new Params(256, 200, 400, 400, 600, 12, 12288);
    }

    /** 同一（军，粗边）两次生效上报的最小间隔（tick） */
    static final int REPORT_GAP = 40;
    /** 统计：生效 / 被去重的上报 */
    long reports, dupReports;

    final Params P;
    final CoarseGrid grid;
    /** 每军一张：终点节点 → 条目，按访问序 LRU */
    private final Map<Object, LinkedHashMap<Long, Entry>> armies = new LinkedHashMap<>();
    private final Map<Object, Map<Segment, Integer>> bad = new LinkedHashMap<>();
    private int tick = Integer.MIN_VALUE;
    private int spentThisTick;
    /** 新建一个盒子折几个节点的工作量（一盒读 1152 格，单测实测约合 20 次展开） */
    static final int BOX_WORK = 20;
    /** 统计：完成的搜索数、展开节点总数、工作量合计；coarse.giveUp 次数（W5-0）；被每军限额挡下的次数 */
    long searches, expanded, work, giveUps, queued;

    public CoarseRoute(Params p) {
        P = p;
        grid = new CoarseGrid(p.maxBoxes());
        trunk = new CoarseTrunk(grid);
    }

    /** 按军共享的细主干路（§2.4），与粗网格同一份盒子版本 */
    public final CoarseTrunk trunk;

    // ---------------- 每个世界一份 ----------------

    private static final Map<Object, CoarseRoute> WORLDS = new WeakHashMap<>();
    private static volatile boolean offThread;

    /** 有过粗网格（WorldChunkBlockChangeMixin 的早退判断，同 McBlockGrid.live）；clearAll 复位 */
    public static volatile boolean live;

    public static synchronized CoarseRoute of(Object world) {
        if (!live) live = true;
        CoarseRoute r = WORLDS.computeIfAbsent(world, k -> new CoarseRoute(Params.DEFAULT));
        if (offThread) {
            offThread = false;
            for (CoarseRoute c : WORLDS.values()) c.reset();
        }
        return r;
    }

    /** 方块变化通知（WorldChunkBlockChangeMixin）；serverThread = false 时下次取用整张清（同 McBlockGrid） */
    public static void blockChanged(Object world, int x, int y, int z, boolean serverThread) {
        if (!serverThread) {
            offThread = true;
            return;
        }
        CoarseRoute r;
        synchronized (CoarseRoute.class) { r = WORLDS.get(world); }
        if (r != null) r.grid.blockChanged(x, y, z);
    }

    public static synchronized void clearAll() {
        live = false;
        WORLDS.clear();
    }

    void reset() {
        grid.clear();
        trunk.clear();
        armies.clear();
        bad.clear();
    }

    // ---------------- 规划 ----------------

    private static final class Route {
        final long[] nodes;
        final long[] stamps;
        final List<Waypoint> wps;
        final int madeAt;

        Route(long[] nodes, long[] stamps, List<Waypoint> wps, int madeAt) {
            this.nodes = nodes; this.stamps = stamps; this.wps = wps; this.madeAt = madeAt;
        }
    }

    private static final class Entry {
        final List<Route> routes = new ArrayList<>();
        /** 在跑的搜索，按起点所在的 32 格片区各一个（同一片区的兵共用，§2.4）；撞上限暂停的也留在这里等重试 */
        final Long2ObjectOpenHashMap<Search> searches = new Long2ObjectOpenHashMap<>();
        int noneUntil = Integer.MIN_VALUE, noneSince = Integer.MIN_VALUE, giveUpUntil = Integer.MIN_VALUE, giveUpSince;
    }

    private LinkedHashMap<Long, Entry> entries(Object army) {
        return armies.computeIfAbsent(army, k -> new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute.Entry> eldest) {
                return size() > RouteParams.COARSE_ARMY_LRU;
            }
        });
    }

    /** 这一军此刻在算（没暂停）的搜索数 */
    int running(Object army) {
        LinkedHashMap<Long, Entry> m = armies.get(army);
        if (m == null) return 0;
        int n = 0;
        for (Entry e : m.values()) for (Search q : e.searches.values()) if (!q.paused) n++;
        return n;
    }

    /** Searches advance only while a caller polls. Reclaim one idle slot when another goal is queued. */
    private boolean releaseAbandonedSlot(Object army, int now) {
        for (Entry entry : armies.get(army).values()) {
            for (Iterator<Search> it = entry.searches.values().iterator(); it.hasNext();) {
                Search search = it.next();
                if (!search.paused && now - search.lastRequested >= RouteParams.COARSE_RETRY) {
                    it.remove();
                    return true;
                }
            }
        }
        return false;
    }

    /** 这一军缓存着几个终点（测试读） */
    int cachedGoals(Object army) {
        LinkedHashMap<Long, Entry> m = armies.get(army);
        return m == null ? 0 : m.size();
    }

    /**
     * 从 (fx, fy, fz) 到 (gx, gy, gz) 的粗路线（状态见 {@link Status}）：READY 带路标（各带代表格，最后一个是终点所在的带）与 walkCost。
     * src 是调用这名兵的网格（只读 cell），now = 服务器 tick
     */
    public Plan plan(Object armyKey, int fx, int fy, int fz, int gx, int gy, int gz, BlockGrid src, int now) {
        return plan(armyKey, anchor(src, fx, fy, fz), anchor(src, gx, gy, gz), fx, fy, fz, gx, gz, src, now);
    }

    /** 起终点节点（anchor），供分片轮询时不再每 tick 重新锚定（CoarseLeg 在算期间每兵每 tick 都问一次）；−1 = 不在任何带上 */
    public long anchorAt(BlockGrid src, int x, int y, int z) {
        return anchor(src, x, y, z);
    }

    /** 节点所在盒重建后该带号是否仍有效（CoarseLeg.poll 检查缓存 Pending 用） */
    boolean nodeValid(BlockGrid src, long node) {
        if (node < 0) return false;
        CoarseGrid.Box b = grid.box(src, CoarseGrid.cx(node), CoarseGrid.sy(node), CoarseGrid.cz(node));
        return b.hasBand(CoarseGrid.band(node));
    }

    /** 同上，起终点节点已锚好 */
    public Plan plan(Object armyKey, long start, long goal, int fx, int fy, int fz, int gx, int gz, BlockGrid src, int now) {
        if (now != tick) {
            tick = now;
            spentThisTick = 0;
        }
        grid.now = now;
        if (goal < 0 || start < 0) return Plan.none(goal < 0 ? Reason.NO_GOAL : Reason.NO_START, now);
        // 锚好之后盒子可能被挤出缓存（条目上限）：重建（同一地形带号相同）
        CoarseGrid.Box gb = grid.box(src, CoarseGrid.cx(goal), CoarseGrid.sy(goal), CoarseGrid.cz(goal));
        CoarseGrid.Box sb = grid.box(src, CoarseGrid.cx(start), CoarseGrid.sy(start), CoarseGrid.cz(start));
        if (!gb.hasBand(CoarseGrid.band(goal))) return Plan.none(Reason.NO_GOAL, now);
        if (!sb.hasBand(CoarseGrid.band(start))) return Plan.none(Reason.NO_START, now);
        Entry e = entries(armyKey).computeIfAbsent(goal, k -> new Entry());
        Map<Segment, Integer> badHere = bad.get(armyKey);
        // 缓存：过期 / 盒子重建过的路线丢掉；起点在某条路线的路标附近就从那里接上
        for (Iterator<Route> it = e.routes.iterator(); it.hasNext(); ) {
            Route r = it.next();
            if (now - r.madeAt > P.routeTtl() || !valid(r)) it.remove();
        }
        for (Route r : e.routes) {
            List<Waypoint> from = join(r, start, fx, fy, fz);
            if (from != null) return Plan.ready(from);
        }
        if (now < e.noneUntil) return Plan.none(Reason.NO_ROUTE, e.noneSince);
        if (now < e.giveUpUntil) return Plan.of(Status.GIVE_UP, null, e.giveUpSince);
        long region = CoarseGrid.node(Math.floorDiv(fx, 32), 0, Math.floorDiv(fz, 32), 0);
        Search search = e.searches.get(region);
        if (search == null || search.paused) {
            if (search != null && now < search.retryAt) return Plan.of(Status.UNEVALUATED, null, search.since);
            if (running(armyKey) >= RouteParams.COARSE_ARMY_SEARCHES && !releaseAbandonedSlot(armyKey, now)) {
                queued++;
                return Plan.QUEUED;
            }
            if (search == null) e.searches.put(region, search = new Search(start, goal, badHere, now, fx, fz, gx, gz));
            else {
                search.paused = false;
                search.level++;
            }
        }
        search.lastRequested = now;
        int budget = Math.min(P.callWork(), P.tickWork() - spentThisTick);
        if (budget <= 0) return Plan.PENDING;
        int used = search.run(src, budget);
        spentThisTick += used;
        work += used;
        Status s = search.status;
        if (s == Status.PENDING) return Plan.PENDING;
        if (s == Status.UNEVALUATED) {
            if (search.level + 1 < RouteParams.COARSE_NODES.length) {
                search.paused = true;
                search.retryAt = now + RouteParams.COARSE_RETRY;
                return Plan.of(Status.UNEVALUATED, null, search.since);
            }
            e.searches.remove(region);
            searches++;
            expanded += search.expanded;
            giveUps++;
            e.giveUpUntil = now + RouteParams.COARSE_GIVE_UP;
            e.giveUpSince = search.since;
            return Plan.of(Status.GIVE_UP, null, search.since);
        }
        Search done = search;
        e.searches.remove(region);
        searches++;
        expanded += done.expanded;
        if (s == Status.NONE) {
            e.noneUntil = now + P.routeTtl() / 4;
            if (e.noneSince == Integer.MIN_VALUE) e.noneSince = now;
            return Plan.none(Reason.NO_ROUTE, e.noneSince);
        }
        e.noneSince = Integer.MIN_VALUE;
        Route r = done.route(now);
        e.routes.add(r);
        if (e.routes.size() > 8) e.routes.remove(0);
        return Plan.ready(r.wps);
    }

    /**
     * 这一军把粗边 seg 记成走不通 badTtl tick；经过这条边的缓存路线作废、在跑的搜索重起。
     * 按（军，粗边）去重限频：同一条边还在走不通期内、且距上次上报不到 reportGap tick 的重复上报不做任何事（同军几十名兵撞同一处时只算一次）
     */
    public void report(Object armyKey, Segment seg, Outcome o, int now) {
        if (o != Outcome.FAILED || seg == null) return;
        Map<Segment, Integer> m = bad.computeIfAbsent(armyKey, k -> new LinkedHashMap<>());
        Integer until = m.get(seg);
        if (until != null && until >= now && until - P.badTtl() + REPORT_GAP > now) {
            dupReports++;
            return;
        }
        m.values().removeIf(u -> u < now);
        m.put(seg, now + P.badTtl());
        reports++;
        LinkedHashMap<Long, Entry> mine = armies.get(armyKey);
        if (mine == null) return;
        for (Entry en : mine.values()) {
            en.routes.removeIf(r -> crosses(r, seg));
            en.noneUntil = Integer.MIN_VALUE;
            en.searches.clear();
        }
    }

    private static boolean crosses(Route r, Segment seg) {
        for (int i = 1; i < r.nodes.length; i++) if (r.nodes[i - 1] == seg.from() && r.nodes[i] == seg.to()) return true;
        return false;
    }

    private boolean valid(Route r) {
        for (int i = 0; i < r.nodes.length; i++) if (!grid.fresh(CoarseGrid.boxOf(r.nodes[i]), r.stamps[i])) return false;
        return true;
    }

    /**
     * 起点能接上路线 r 的哪一处：起点节点就在路线上，或离某个路标 ≤ reuse 格（同高 ±3）；返回从那里所在那段主干路的段首往后的路标
     *（段首离接点 ≤ TRUNK_LEN：兵从段首接上整段主干路，各兵的段切法与整条路线相同）
     */
    private List<Waypoint> join(Route r, long start, int fx, int fy, int fz) {
        int i = joinAt(r, start, fx, fy, fz);
        if (i < 0) return null;
        while (i > 0 && r.wps.get(i - 1).seg() == r.wps.get(i).seg()) i--;
        return r.wps.subList(i, r.wps.size());
    }

    private int joinAt(Route r, long start, int fx, int fy, int fz) {
        int best = -1;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < r.wps.size(); i++) {
            Waypoint w = r.wps.get(i);
            if (w.node() == start) return i;
            double d = Math.hypot(w.x() - fx, w.z() - fz);
            if (d <= P.reuse() && Math.abs(w.y() - fy) <= 3 && d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    /** 点 (x, y, z) 所在的节点：本格或下面 8 格内第一个可站格所在的带；都没有就找本盒与上下盒里离它最近的可站格；还没有为 −1 */
    long anchor(BlockGrid src, int x, int y, int z) {
        for (int dy = 0; dy >= -8; dy--) {
            long n = grid.nodeAt(src, x, y + dy, z);
            if (n >= 0) return n;
        }
        int cx = CoarseGrid.floorDiv(x, CoarseGrid.W), cz = CoarseGrid.floorDiv(z, CoarseGrid.W), sy = CoarseGrid.floorDiv(y, CoarseGrid.H);
        long best = -1;
        double bd = Double.MAX_VALUE;
        for (int s = sy - 1; s <= sy + 1; s++) {
            CoarseGrid.Box b = grid.box(src, cx, s, cz);
            for (int k = 1; k <= b.bands; k++) {
                double d = CoarseGrid.dist(x, y, z, b.repX(k), b.repY(k), b.repZ(k));
                if (d < bd) { bd = d; best = CoarseGrid.node(cx, s, cz, k); }
            }
        }
        return best;
    }

    // ---------------- W5-0b 挖直线的盒摘要 ----------------

    /**
     * 从 a 到 b 的直线（脚、头两格）按盒摘要估的挖掘量：length = 直线长度（格）；solid = 估计要挖的格数（每步按所在盒那两层的实心占比）；
     * hard = 直线经过的盒在那两层有挖不动格，或盒子未加载（偏保守，宿主比价按 ∞）。只读 / 建盒，不另读格（盒子按需建，与搜索同一份缓存）
     */
    public record DigLine(double length, double solid, boolean hard) {}

    public DigLine digLine(BlockGrid src, int ax, int ay, int az, int bx, int by, int bz) {
        double len = CoarseGrid.dist(ax, ay, az, bx, by, bz);
        int n = Math.max(1, (int) Math.ceil(Math.max(Math.abs(bx - ax), Math.abs(bz - az))));
        double solid = 0, cells = CoarseGrid.W * CoarseGrid.W, step = len / n;
        for (int i = 1; i <= n; i++) {
            int x = ax + Math.round((float) (bx - ax) * i / n), z = az + Math.round((float) (bz - az) * i / n), y = ay + Math.round((float) (by - ay) * i / n);
            for (int yy = y; yy <= y + 1; yy++) {
                CoarseGrid.Box b = grid.box(src, CoarseGrid.floorDiv(x, CoarseGrid.W), CoarseGrid.floorDiv(yy, CoarseGrid.H), CoarseGrid.floorDiv(z, CoarseGrid.W));
                if (b.solid == null) return new DigLine(len, solid, true);
                int ly = yy - b.sy * CoarseGrid.H;
                if (b.hard[ly] > 0) return new DigLine(len, solid, true);
                solid += b.solid[ly] / cells * step;
            }
        }
        return new DigLine(len, solid, false);
    }

    // ---------------- A* ----------------

    private static final class Rec {
        final long node;
        double g;
        long parent;
        boolean closed;

        Rec(long node) { this.node = node; }
    }

    private record Open(long node, double f, double g) {}

    private final class Search {
        final long start, goal;
        final Map<Segment, Integer> badEdges;
        final int now, minCx, maxCx, minCz, maxCz, gx, gy, gz;
        /** 展开上限级别（RouteParams.COARSE_NODES 下标）；撞上限后暂停到 retryAt；since = 起算 tick */
        int level, retryAt, lastRequested;
        final int since;
        boolean paused;
        final Long2ObjectOpenHashMap<Rec> recs = new Long2ObjectOpenHashMap<>();
        final PriorityQueue<Open> open = new PriorityQueue<>((a, b) -> a.f != b.f ? Double.compare(a.f, b.f) : Double.compare(b.g, a.g));
        int expanded;
        long found = -1;

        Search(long start, long goal, Map<Segment, Integer> badEdges, int now, int fx, int fz, int tx, int tz) {
            this.start = start; this.goal = goal; this.badEdges = badEdges; this.now = now; this.since = now;
            int m = P.margin();
            minCx = CoarseGrid.floorDiv(Math.min(fx, tx) - m, CoarseGrid.W);
            maxCx = CoarseGrid.floorDiv(Math.max(fx, tx) + m, CoarseGrid.W);
            minCz = CoarseGrid.floorDiv(Math.min(fz, tz) - m, CoarseGrid.W);
            maxCz = CoarseGrid.floorDiv(Math.max(fz, tz) + m, CoarseGrid.W);
            CoarseGrid.Box gb = grid.cached(CoarseGrid.boxOf(goal));
            int gb0 = CoarseGrid.band(goal);
            if (gb != null && gb.hasBand(gb0)) {
                gx = gb.repX(gb0); gy = gb.repY(gb0); gz = gb.repZ(gb0);
            } else {
                gx = tx; gy = CoarseGrid.sy(goal) * CoarseGrid.H + CoarseGrid.H / 2; gz = tz;
            }
            Rec r = new Rec(start);
            r.g = 0;
            r.parent = -1;
            recs.put(start, r);
            open.add(new Open(start, h(start), 0));
        }

        double h(long n) {
            CoarseGrid.Box b = grid.cached(CoarseGrid.boxOf(n));
            if (b == null) return 0;
            int k = CoarseGrid.band(n);
            if (k != 0 && !b.hasBand(k)) return 0;
            return CoarseGrid.dist(b.repX(k), b.repY(k), b.repZ(k), gx, gy, gz);
        }

        Status status = Status.PENDING;

        /**
         * 最多做 budget 的工作量（展开节点 + 新建盒子 × BOX_WORK），结果写进 status；返回实际用掉的量。撞上这一级展开上限 = UNEVALUATED（开表留着，升级后接着算）。
         * 另受寻路墙钟上限 NavBudget.yieldNow（生产开、GameTest / 单测关，determinism.md §7）
         */
        int run(BlockGrid src, int budget) {
            long built0 = grid.built, expandedHere = 0;
            int used = 0;
            status = Status.PENDING;
            while (!open.isEmpty()) {
                used = (int) (expandedHere + (grid.built - built0) * BOX_WORK);
                if (used >= budget) return used;
                if ((expandedHere & 15) == 15 && io.github.noncontextual.playerecho.brain.control.nav.NavBudget.yieldNow()) return used;
                if (expanded >= RouteParams.COARSE_NODES[level]) {
                    status = Status.UNEVALUATED;
                    return used;
                }
                Open o = open.poll();
                Rec r = recs.get(o.node);
                if (r.closed || o.g > r.g) continue;
                r.closed = true;
                if (o.node == goal) {
                    found = o.node;
                    status = Status.READY;
                    return used;
                }
                expanded++;
                expandedHere++;
                expand(src, r);
            }
            status = Status.NONE;
            return (int) (expandedHere + (grid.built - built0) * BOX_WORK);
        }

        private void expand(BlockGrid src, Rec r) {
            long n = r.node;
            int cx = CoarseGrid.cx(n), sy = CoarseGrid.sy(n), cz = CoarseGrid.cz(n), k = CoarseGrid.band(n);
            if (k == 0) return;
            CoarseGrid.Box b = grid.box(src, cx, sy, cz);
            if (!b.hasBand(k)) return;
            if (b.to == null || b.to[k] == null) grid.walkEdges(src, b, k);
            long[] to = b.to[k];
            double[] c = b.cost[k];
            for (int j = 0; j < to.length; j++) if (!Double.isNaN(c[j])) relax(r, to[j], c[j]);
        }

        private void relax(Rec from, long to, double cost) {
            int cx = CoarseGrid.cx(to), cz = CoarseGrid.cz(to);
            if (cx < minCx || cx > maxCx || cz < minCz || cz > maxCz) return;
            if (badEdges != null) {
                Integer until = badEdges.get(new Segment(from.node, to));
                if (until != null && until >= now) return;
            }
            double g = from.g + cost;
            Rec r = recs.get(to);
            if (r == null) {
                r = new Rec(to);
                r.g = Double.MAX_VALUE;
                recs.put(to, r);
            }
            if (r.closed || g >= r.g) return;
            r.g = g;
            r.parent = from.node;
            open.add(new Open(to, g + h(to), g));
        }

        Route route(int made) {
            LongArrayList path = new LongArrayList();
            for (long n = found; n != -1; n = recs.get(n).parent) path.add(0, n);
            long[] nodes = path.toLongArray();
            long[] stamps = new long[nodes.length];
            List<Waypoint> wps = new ArrayList<>(nodes.length);
            int seg = 0;
            double run = 0;
            for (int i = 0; i < nodes.length; i++) {
                CoarseGrid.Box b = grid.cached(CoarseGrid.boxOf(nodes[i]));
                int k = CoarseGrid.band(nodes[i]);
                if (b == null || (k != 0 && !b.hasBand(k))) { stamps[i] = -1; continue; }
                stamps[i] = b.stamp;

                if (!wps.isEmpty()) {
                    Waypoint prev = wps.get(wps.size() - 1);
                    double step = CoarseGrid.dist(prev.x(), prev.y(), prev.z(), b.repX(k), b.repY(k), b.repZ(k));
                    if (run + step > TRUNK_LEN && run > 0) {
                        seg++;
                        run = 0;
                    }
                    run += step;
                }
                wps.add(new Waypoint(b.repX(k), b.repY(k), b.repZ(k), nodes[i], seg, recs.get(nodes[i]).g * Moves.SPRINT));
            }
            return new Route(nodes, stamps, List.copyOf(wps), made);
        }
    }

    // ---------------- 测量 ----------------

    public long boxesBuilt() { return grid.built; }
    public long cellReads() { return grid.reads; }
    public long searches() { return searches; }
    public long expanded() { return expanded; }
    /** 规划用掉的工作量合计（展开节点 + 新建盒子 × BOX_WORK） */
    public long work() { return work; }
    /** coarse.giveUp：最后一级展开上限仍撞、粗层放弃这个终点的次数（W5-0） */
    public long giveUps() { return giveUps; }
    /** 被每军在算限额挡下的次数 */
    public long queued() { return queued; }
}
