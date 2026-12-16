package io.github.noncontextual.playerecho.brain.control.route.coarse;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CoarseRouteTest {
    /** y < 0 实心地面，其余空气；|x|、|z| > bound 当未加载；set 覆盖单格；unbreakable 格挖不动 */
    static final class Grid implements BlockGrid {
        final Map<Long, Integer> cells = new HashMap<>();
        int bound = 400;
        /** 世界底（以下回 UNLOADED，同 McBlockGrid）与地面顶（y < ground 实心） */
        int bottom = Integer.MIN_VALUE, ground = 0;
        int breakTicks = NO_BREAK;
        long reads;

        static long k(int x, int y, int z) {
            return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
        }

        Grid box(int x0, int y0, int z0, int x1, int y1, int z1, int cell) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) cells.put(k(x, y, z), cell);
            return this;
        }

        @Override
        public int cell(int x, int y, int z) {
            reads++;
            if (Math.abs(x) > bound || Math.abs(z) > bound || y < bottom) return Cell.UNLOADED;
            Integer c = cells.get(k(x, y, z));
            return c != null ? c : y < ground ? Cell.SOLID : Cell.OPEN;
        }

        @Override
        public int breakTicks(int x, int y, int z) {
            return Cell.has(cell(x, y, z), Cell.SOLID) ? breakTicks : 0;
        }

        @Override
        public boolean hasBlocks() {
            return false;
        }
    }

    static CoarseRoute.Plan plan(CoarseRoute r, Grid g, Object army, int[] from, int[] to, int now) {
        // 分片：一次调用的工作量不够就下一 tick 接着（与游戏里一致）；未评估的等重试后升级接着算
        for (int t = 0; t < 5000; t++) {
            CoarseRoute.Plan p = r.plan(army, from[0], from[1], from[2], to[0], to[1], to[2], g, now + t);
            if (p.status() != CoarseRoute.Status.PENDING && p.status() != CoarseRoute.Status.UNEVALUATED && p.status() != CoarseRoute.Status.QUEUED) {
                if (t > 0) System.out.printf("plan took %d ticks%n", t + 1);
                return p;
            }
        }
        throw new AssertionError("still pending");
    }

    static double length(List<CoarseRoute.Waypoint> w) {
        double s = 0;
        for (int i = 1; i < w.size(); i++) s += CoarseGrid.dist(w.get(i - 1).x(), w.get(i - 1).y(), w.get(i - 1).z(), w.get(i).x(), w.get(i).y(), w.get(i).z());
        return s;
    }

    /** 城市楼的简化：z = 10 一堵 x −100…100、6 格高、挖不动的墙，起点 (0, 0, 0)、终点 (0, 0, 20)。绕路在细搜索 ±72 盒外 */
    static Grid wall() {
        return new Grid().box(-100, 0, 10, 100, 5, 10, Cell.SOLID);
    }

    /** 世界底 y = −64（同 McBlockGrid：底以下回 UNLOADED），地面一层在 −61、脚在 −60：最低一层盒子（−64…−49）读 −65 不能让整盒不可过（city_route_compare_1120 发现 1） */
    @Test
    void groundNearWorldBottomAnchors() {
        Grid g = new Grid();
        g.bottom = -64;
        g.ground = -60;
        g.box(-100, -60, 10, 100, -55, 10, Cell.SOLID);
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseRoute.Plan p = plan(r, g, "a", new int[]{0, -60, 0}, new int[]{0, -60, 20}, 0);
        assertEquals(CoarseRoute.Status.READY, p.status(), "reason " + p.reason());
        // 在 y = −64 站着（脚下是虚空）不是可站格
        assertEquals(-1, r.grid.nodeAt(g, 0, -64, 0));
    }

    @Test
    void wallDetourBeyondFineBox() {
        Grid g = wall();
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseRoute.Plan p = plan(r, g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 0);
        assertEquals(CoarseRoute.Status.READY, p.status());
        List<CoarseRoute.Waypoint> w = p.waypoints();
        int maxAbsX = 0;
        for (CoarseRoute.Waypoint x : w) maxAbsX = Math.max(maxAbsX, Math.abs(x.x()));
        assertTrue(maxAbsX >= 96, "route must go round the wall end, max |x| = " + maxAbsX);
        CoarseRoute.Waypoint last = w.get(w.size() - 1);
        assertTrue(last.z() > 10 && Math.hypot(last.x(), last.z() - 20) < 8, "ends at the goal side: " + last);
        double len = length(w);
        // 真绕路（任意角度）≈ 2 × hypot(100, 10) ≈ 201；有斜边后代表格的折线可略短于它（代表格在盒内任一格），允许到 190；上限允许 25% 折线损耗
        assertTrue(len > 190 && len < 280, "length " + len);
        System.out.printf("wall: %d waypoints, length %.0f, expanded %d, boxes %d, reads %d, work %d%n",
                w.size(), len, r.expanded(), r.boxesBuilt(), r.cellReads(), r.work());
    }

    @Test
    void wallWithoutEndHasNoWalkRoute() {
        // 墙把整片可加载区切成两半：粗网格也没有走路路线（应交回原回退链）
        Grid g = new Grid().box(-400, 0, 10, 400, 5, 10, Cell.SOLID);
        g.bound = 120;
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseRoute.Plan p = plan(r, g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 0);
        assertEquals(CoarseRoute.Status.NONE, p.status());
        assertEquals(CoarseRoute.Reason.NO_ROUTE, p.reason());
        // 再问：仍 NONE，since 不变（M0 的 unreachable(goal, reason, since)）
        CoarseRoute.Plan again = plan(r, g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 50);
        assertEquals(p.since(), again.since());
    }

    /** W5-0：粗层只判绕——挖得再快也绕（挖还是绕交宿主比价）；路标累计 g 单调、walkCost = 末减首（tick） */
    @Test
    void walkOnlyDetoursEvenWhenDigIsCheap() {
        Grid g = wall();
        g.breakTicks = 2;
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseRoute.Plan p = plan(r, g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 0);
        assertEquals(CoarseRoute.Status.READY, p.status());
        int maxAbsX = 0;
        for (CoarseRoute.Waypoint x : p.waypoints()) maxAbsX = Math.max(maxAbsX, Math.abs(x.x()));
        assertTrue(maxAbsX >= 95, "goes around the wall end, max |x| = " + maxAbsX);
        List<CoarseRoute.Waypoint> w = p.waypoints();
        for (int i = 1; i < w.size(); i++) assertTrue(w.get(i).g() >= w.get(i - 1).g());
        assertEquals(w.get(w.size() - 1).g() - w.get(0).g(), p.result().walkCost(), 1e-9);
        assertTrue(p.result().walkCost() >= length(w) * io.github.noncontextual.playerecho.brain.control.nav.Moves.SPRINT - 1e-6);
    }

    /** W5-0b 盒摘要：可挖墙按两层实心占比估格数；挖不动位（Cell.UNBREAKABLE）或未加载 = hard */
    @Test
    void digLineSummary() {
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseRoute.DigLine d = r.digLine(wall(), 0, 0, 0, 0, 0, 20);
        assertFalse(d.hard());
        assertEquals(20, d.length(), 1e-9);
        // 墙厚 1、跨过脚与头两层：估 2 格（盒里那两层各 8 / 64 实心 × 盒内 8 步）
        assertEquals(2, d.solid(), 0.5);
        Grid hard = new Grid().box(-100, 0, 10, 100, 5, 10, Cell.SOLID | Cell.UNBREAKABLE);
        assertTrue(new CoarseRoute(CoarseRoute.Params.DEFAULT).digLine(hard, 0, 0, 0, 0, 0, 20).hard());
        // 挖不动的格只在别的层（盒底一层基岩）：不碍这条直线
        Grid floor = new Grid().box(-40, -16, -40, 40, -16, 40, Cell.SOLID | Cell.UNBREAKABLE).box(-100, 0, 10, 100, 5, 10, Cell.SOLID);
        assertFalse(new CoarseRoute(CoarseRoute.Params.DEFAULT).digLine(floor, 0, 0, 0, 0, 0, 20).hard());
        Grid unloaded = wall();
        unloaded.bound = 15;
        assertTrue(new CoarseRoute(CoarseRoute.Params.DEFAULT).digLine(unloaded, 0, 0, 0, 0, 0, 20).hard());
    }

    /** W5-0：撞上展开上限 = UNEVALUATED（不是 NONE），COARSE_RETRY 后升一级接着算；最后一级仍撞 = GIVE_UP，计 coarse.giveUp，COARSE_GIVE_UP 内不再算 */
    @Test
    void unevaluatedEscalatesThenGivesUp() {
        int[] caps = io.github.noncontextual.playerecho.brain.control.route.RouteParams.COARSE_NODES, was = caps.clone();
        try {
            caps[0] = 10; caps[1] = 20; caps[2] = 40;
            Grid g = wall();
            CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
            CoarseRoute.Plan p = null;
            int t = 0;
            for (; t < 50; t++) {
                p = r.plan("a", 0, 0, 0, 0, 0, 20, g, t);
                if (p.status() != CoarseRoute.Status.PENDING) break;
            }
            assertEquals(CoarseRoute.Status.UNEVALUATED, p.status());
            int first = t;
            assertEquals(CoarseRoute.Status.UNEVALUATED, r.plan("a", 0, 0, 0, 0, 0, 20, g, first + io.github.noncontextual.playerecho.brain.control.route.RouteParams.COARSE_RETRY - 1).status(), "waits before retrying");
            assertEquals(0, r.running("a"), "a paused search does not count against the army limit");
            for (t = first + io.github.noncontextual.playerecho.brain.control.route.RouteParams.COARSE_RETRY; t < first + 1000; t++) {
                p = r.plan("a", 0, 0, 0, 0, 0, 20, g, t);
                if (p.status() == CoarseRoute.Status.GIVE_UP) break;
            }
            assertEquals(CoarseRoute.Status.GIVE_UP, p.status());
            assertEquals(1, r.giveUps());
            assertEquals(CoarseRoute.Status.GIVE_UP, r.plan("a", 0, 0, 0, 0, 0, 20, g, t + 1).status());
            // 上限够大：同一题照旧升级后算完
            caps[2] = 100000;
            CoarseRoute r2 = new CoarseRoute(CoarseRoute.Params.DEFAULT);
            assertEquals(CoarseRoute.Status.READY, plan(r2, g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 0).status());
            assertEquals(0, r2.giveUps());
        } finally {
            System.arraycopy(was, 0, caps, 0, caps.length);
        }
    }

    /** W5-0：搜尽无路 = NONE（不是未评估） */
    @Test
    void exhaustedIsNoneNotUnevaluated() {
        Grid g = new Grid().box(-300, 0, 10, 300, 5, 10, Cell.SOLID);
        g.bound = 120;
        CoarseRoute.Plan p = plan(new CoarseRoute(CoarseRoute.Params.DEFAULT), g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 0);
        assertEquals(CoarseRoute.Status.NONE, p.status());
        assertEquals(CoarseRoute.Reason.NO_ROUTE, p.reason());
    }

    /** W5-0：每军同时在算 ≤ COARSE_ARMY_SEARCHES，多出来的 QUEUED；别的军不受影响 */
    @Test
    void armySearchLimit() {
        Grid g = wall();
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        int lim = io.github.noncontextual.playerecho.brain.control.route.RouteParams.COARSE_ARMY_SEARCHES;
        for (int i = 0; i < lim; i++) assertEquals(CoarseRoute.Status.PENDING, r.plan("a", 0, 0, 0, i * 20, 0, 40, g, i).status(), "goal " + i);
        assertEquals(lim, r.running("a"));
        assertEquals(CoarseRoute.Status.QUEUED, r.plan("a", 0, 0, 0, 90, 0, 40, g, lim).status());
        assertEquals(1, r.queued());
        assertNotEquals(CoarseRoute.Status.QUEUED, r.plan("b", 0, 0, 0, 90, 0, 40, g, lim).status());
    }

    @Test
    void abandonedChasesReleaseSlotsForWaitingSoldiers() {
        Grid g = wall();
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        int slots = io.github.noncontextual.playerecho.brain.control.route.RouteParams.COARSE_ARMY_SEARCHES;
        for (int i = 0; i < slots; i++) {
            assertEquals(CoarseRoute.Status.PENDING, r.plan("a", 0, 0, 0, i * 20, 0, 40, g, i).status());
        }
        assertEquals(CoarseRoute.Status.QUEUED, r.plan("a", 0, 0, 0, 90, 0, 40, g, slots).status());
        // The old chasers stop polling. Two soldiers at the wall keep pursuing the new goal.
        CoarseLeg first = new CoarseLeg(), second = new CoarseLeg();
        for (int now = slots + 1; now < 2000; now++) {
            first.steer(0, 0, 0, 90, 0, 40, r, "a", true, g, now);
            second.steer(1, 0, 0, 90, 0, 40, r, "a", true, g, now);
            if (first.active() && second.active()) return;
        }
        fail("both chasers still waiting for the abandoned searches");
    }

    /** W5-0：缓存按军 LRU，每军 ≤ COARSE_ARMY_LRU 个终点，不整表清；别的军的条目留着 */
    @Test
    void perArmyLru() {
        Grid g = new Grid();
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        r.plan("b", 0, 0, 0, 4, 0, 4, g, 0);
        int lru = io.github.noncontextual.playerecho.brain.control.route.RouteParams.COARSE_ARMY_LRU;
        for (int i = 0; i < lru + 10; i++) plan(r, g, "a", new int[]{0, 0, 0}, new int[]{8 * (i % 20) - 80, 0, 8 * (i / 20) + 4}, i * 10);
        assertEquals(lru, r.cachedGoals("a"));
        assertEquals(1, r.cachedGoals("b"));
    }

    /** W5-0b 挖不动位：只给 SOLID / TALL / LOW 格置；盒子按层数（不另读） */
    @Test
    void unbreakableCountedPerLayer() {
        Grid g = new Grid().box(0, 3, 0, 7, 3, 7, Cell.SOLID | Cell.UNBREAKABLE).box(0, 5, 0, 3, 5, 7, Cell.SOLID);
        CoarseGrid grid = new CoarseGrid(100);
        long reads = g.reads;
        CoarseGrid.Box b = grid.box(g, 0, 0, 0);
        long built = g.reads - reads;
        assertEquals(64, b.hard[3]);
        assertEquals(0, b.solid[3]);
        assertEquals(32, b.solid[5]);
        assertEquals(0, b.hard[5]);
        assertEquals(64 * (CoarseGrid.H + 2), built, "counting adds no reads");
    }

    /** W5-5a / r4：在算的规划不因终点挪动作废、在算期间照原终点走（只走路）；拒掉的终点 TTL 内 engage 不再要 */
    @Test
    void legPendingWalksOnAndRejects() {
        Grid g = wall();
        g.bound = 104;
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseLeg leg = new CoarseLeg();
        assertNull(leg.steer(0, 0, -40, 0, 0, 20, r, "a", true, g, 0));
        assertTrue(leg.pending() && leg.walkOnly());
        // 终点挪了 20 格（> SLACK 16）：在算的不作废
        assertNull(leg.steer(0, 0, -40, 20, 0, 20, r, "a", true, g, 1));
        assertTrue(leg.pending() || leg.active());
        for (int t = 2; t < 400 && !leg.active(); t++) leg.steer(0, 0, -40, 20, 0, 20, r, "a", true, g, t);
        assertTrue(leg.active() && leg.fresh() && !leg.walkOnly());
        assertEquals(4, Math.floorMod(leg.goalX(), CoarseGrid.W), "chase goal quantized to the box centre");
        assertTrue(leg.walkCost() > 0 && leg.walkCost() < Double.POSITIVE_INFINITY);
        leg.verdict(true, 500);
        assertFalse(leg.active());
        assertEquals(1, leg.digs);
        assertFalse(leg.engage(0, 0, -40, 20, 0, 20, 501));
        assertFalse(leg.engage(0, 0, -40, 20, 0, 20, 500 + io.github.noncontextual.playerecho.brain.control.route.RouteParams.COARSE_REJECT_TTL - 1));
        assertTrue(leg.engage(0, 0, -40, 20, 0, 20, 500 + io.github.noncontextual.playerecho.brain.control.route.RouteParams.COARSE_REJECT_TTL));
    }

    /** W5 L7 基线追加（过线⑥）：未加载的盒（BLOCKED）进缓存，不每次碰到都重建；BLOCKED_TTL 后重读，方块变化照常标脏 */
    @Test
    void blockedBoxCached() {
        Grid g = new Grid();
        g.bound = 10;
        CoarseGrid grid = new CoarseGrid(100);
        grid.now = 0;
        assertEquals(CoarseGrid.BLOCKED, grid.box(g, 5, 0, 0).kind);
        for (int i = 0; i < 50; i++) grid.box(g, 5, 0, 0);
        assertEquals(1, grid.built, "built once");
        grid.now = CoarseGrid.BLOCKED_TTL - 1;
        grid.box(g, 5, 0, 0);
        assertEquals(1, grid.built);
        grid.now = CoarseGrid.BLOCKED_TTL;
        g.bound = 400;
        assertEquals(CoarseGrid.WALK, grid.box(g, 5, 0, 0).kind, "chunk loaded: read again after the TTL");
        assertEquals(2, grid.built);
        grid.blockChanged(40, 3, 3);
        grid.box(g, 5, 0, 0);
        assertEquals(3, grid.built, "block change marks dirty as before");
    }

    /** W5-7 封死终点：挖不动位围住的小空腔判封死；可挖的墙、起点在里面、通到外面都不算 */
    @Test
    void sealedGoal() {
        int hard = Cell.SOLID | Cell.UNBREAKABLE;
        Grid g = new Grid().box(-1, 0, -1, 1, 3, 1, hard).box(0, 1, 0, 0, 2, 0, Cell.OPEN);
        assertTrue(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.sealed(g, 0, 1, 0, 20, 0, 20));
        assertFalse(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.sealed(g, 0, 1, 0, 0, 2, 0), "start inside");
        Grid soft = new Grid().box(-1, 0, -1, 1, 3, 1, hard).box(1, 1, 0, 1, 1, 0, Cell.SOLID).box(0, 1, 0, 0, 2, 0, Cell.OPEN);
        assertFalse(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.sealed(soft, 0, 1, 0, 20, 0, 20), "one diggable side");
        Grid open = new Grid().box(-1, 0, -1, 1, 3, 1, hard).box(0, 1, 0, 0, 3, 0, Cell.OPEN);
        assertFalse(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.sealed(open, 0, 1, 0, 20, 0, 20), "open to the sky");
        assertFalse(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.sealed(new Grid(), 0, 0, 0, 20, 0, 20), "open field");
    }

    /** W5-7 起点过期：位移超过 0.4 × tick + 3 或已不在要接的路上 */
    @Test
    void staleSearchStart() {
        assertFalse(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.staleStart(2.9, 0, false));
        assertTrue(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.staleStart(3.1, 0, false));
        // 疾跑 0.28 格 / tick 走 100 tick = 28 格 < 43：不作废；被挪走 150 格：作废
        assertFalse(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.staleStart(28, 100, false));
        assertTrue(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.staleStart(150, 100, false));
        assertTrue(io.github.noncontextual.playerecho.brain.control.nav.PathSearch.staleStart(0, 10, true));
    }

    @Test
    void stairsConnectHeightBands() {
        // 高台 x 20…60、z 0…40、顶面 y = 10（站在 y 10）；四面是 10 格高的崖。台阶：x 8…17 每格高一层（z 18…20），通到台边
        Grid g = new Grid().box(20, 0, 0, 60, 9, 40, Cell.SOLID);
        int[] from = {0, 0, 19}, to = {40, 10, 20};
        CoarseRoute r0 = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        assertEquals(CoarseRoute.Status.NONE, plan(r0, g, "a", from, to, 0).status(), "no stairs: cliff only");
        for (int i = 0; i < 12; i++) g.box(8 + i, 0, 18, 8 + i, i - 2, 20, Cell.SOLID);
        // 改了方块：通知粗网格（同 WorldChunkBlockChangeMixin），之前的 NONE 也作废
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseRoute.Plan p = plan(r, g, "a", from, to, 0);
        assertEquals(CoarseRoute.Status.READY, p.status());
        List<CoarseRoute.Waypoint> w = p.waypoints();
        assertEquals(10, w.get(w.size() - 1).y(), "ends on the plateau");
        boolean onStairs = false;
        for (CoarseRoute.Waypoint x : w) if (x.x() >= 8 && x.x() <= 20 && x.y() > 0 && x.y() < 10) onStairs = true;
        assertTrue(onStairs, "route climbs the stairs: " + w);
    }

    @Test
    void failureReportReplansOtherWay() {
        // 墙 x −100…100，两个缺口：x = −30（近）与 x = 60（远）。报告近缺口那段走不通 → 换远缺口
        Grid g = new Grid().box(-100, 0, 10, 100, 5, 10, Cell.SOLID).box(-31, 0, 10, -29, 5, 10, Cell.OPEN).box(59, 0, 10, 61, 5, 10, Cell.OPEN);
        g.bound = 104;  // 墙两端外面未加载：只有缺口能过
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        int[] from = {0, 0, 0}, to = {0, 0, 20};
        CoarseRoute.Plan p = plan(r, g, "a", from, to, 0);
        assertEquals(CoarseRoute.Status.READY, p.status());
        assertTrue(crossesNear(p.waypoints(), -30), "first route uses the near gap: " + p.waypoints());
        // 失败只标在边上（§2.7 修订：卡口从相邻带绕进去是另一条边）：每次把这条路线穿墙的那条边报掉、重规划，几次内换到远缺口
        CoarseRoute.Plan q = p;
        int rounds = 0;
        while (crossesNear(q.waypoints(), -30) && rounds++ < 10) {
            List<CoarseRoute.Waypoint> w = q.waypoints();
            for (int i = 1; i < w.size(); i++)
                if ((w.get(i - 1).z() < 10) != (w.get(i).z() < 10) || w.get(i - 1).z() == 10 || w.get(i).z() == 10)
                    r.report("a", new CoarseRoute.Segment(w.get(i - 1).node(), w.get(i).node()), CoarseRoute.Outcome.FAILED, 10);
            q = plan(r, g, "a", from, to, 11);
            assertEquals(CoarseRoute.Status.READY, q.status());
        }
        System.out.printf("failure report: switched gap after %d report rounds%n", rounds);
        assertTrue(crossesNear(q.waypoints(), 60), "replanned through the far gap: " + q.waypoints());
        // 另一军没报告过：照旧走近缺口
        assertTrue(crossesNear(plan(r, g, "b", from, to, 12).waypoints(), -30));
        // 同一条边重复上报（同军别的兵撞同一处）被去重，不清缓存
        long reports = r.reports;
        CoarseRoute.Waypoint a0 = q.waypoints().get(0), a1 = q.waypoints().get(1);
        r.report("a", new CoarseRoute.Segment(a0.node(), a1.node()), CoarseRoute.Outcome.FAILED, 20);
        r.report("a", new CoarseRoute.Segment(a0.node(), a1.node()), CoarseRoute.Outcome.FAILED, 21);
        assertEquals(reports + 1, r.reports);
        assertEquals(1, r.dupReports);
        // 过了 badTtl，近缺口重新可用
        assertTrue(crossesNear(plan(r, g, "a", from, to, 21 + CoarseRoute.Params.DEFAULT.badTtl() + 1).waypoints(), -30));
    }

    static boolean crossesNear(List<CoarseRoute.Waypoint> w, int x) {
        for (int i = 1; i < w.size(); i++) {
            CoarseRoute.Waypoint a = w.get(i - 1), b = w.get(i);
            if ((a.z() < 10) != (b.z() < 10) && Math.abs((a.x() + b.x()) / 2.0 - x) <= 12) return true;
        }
        return false;
    }

    @Test
    void armySharesRouteAndBlockChangeInvalidates() {
        Grid g = wall();
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseRoute.Plan p = plan(r, g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 0);
        long searches = r.searches(), boxes = r.boxesBuilt();
        // 同军另一名兵在 5 格外、同一终点：接上同一条，不再搜索、不读世界
        long reads = g.reads;
        CoarseRoute.Plan q = r.plan("a", 5, 0, 2, 0, 0, 20, g, 1);
        assertEquals(CoarseRoute.Status.READY, q.status());
        assertEquals(searches, r.searches());
        assertEquals(boxes, r.boxesBuilt());
        assertTrue(g.reads - reads < 64, "join reads " + (g.reads - reads));
        // 路线经过的地方放一块：只标脏，缓存路线照用（不重搜、不重建）
        CoarseRoute.Waypoint mid = p.waypoints().get(p.waypoints().size() / 2);
        g.box(mid.x(), mid.y() + 3, mid.z(), mid.x(), mid.y() + 3, mid.z(), Cell.SOLID);
        for (int i = 0; i < 2000; i++) r.grid.blockChanged(mid.x(), mid.y() + 3, mid.z());  // 爆炸式的连串变化：每次只是一次哈希查找
        assertEquals(CoarseRoute.Status.READY, r.plan("a", 0, 0, 0, 0, 0, 20, g, 2).status());
        assertEquals(searches, r.searches());
        assertEquals(boxes, r.boxesBuilt());
        // 另一军的搜索碰到脏盒：在搜索预算内重建（只那一盒），之后 a 军经过它的路线过期、重搜
        plan(r, g, "b", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 3);
        assertEquals(1, r.grid.rebuilds);
        assertTrue(r.boxesBuilt() - boxes <= 1, "only the dirty box rebuilt: " + (r.boxesBuilt() - boxes));
        long s2 = r.searches();
        plan(r, g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 4);
        assertEquals(s2 + 1, r.searches());
    }

    @Test
    void legSteersToWaypointsAndReportsOnFailure() {
        Grid g = new Grid().box(-100, 0, 10, 100, 5, 10, Cell.SOLID).box(-31, 0, 10, -29, 5, 10, Cell.OPEN).box(59, 0, 10, 61, 5, 10, Cell.OPEN);
        g.bound = 104;
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        CoarseLeg leg = new CoarseLeg();
        // 终点在细搜索盒内、刚开始：不接管（engage 只在盒外或停滞时要）
        assertNull(leg.steer(0, 0, 0, 0, 0, 20, r, "a", false, g, 0));
        assertFalse(leg.active() || leg.pending());
        // 远终点（z 差 60 > FINE_REACH）：接管，分片算完后给路标，在两段主干路之内
        int[] w = null;
        for (int t = 1; t < 200 && !leg.active(); t++) w = leg.steer(0, 0, -40, 0, 0, 20, r, "a", false, g, t);
        assertTrue(leg.active());
        w = leg.steer(0, 0, -40, 0, 0, 20);
        assertNotNull(w);
        assertTrue(Math.hypot(w[0], w[2] + 40) <= 2 * CoarseRoute.TRUNK_LEN + 12, "waypoint within reach: " + java.util.Arrays.toString(w));
        // 往这个路标的细搜索失败 → 报告这一段、重规划：新路线不再走报告过的那几条粗边（或判到不了），不原地重试
        List<CoarseRoute.Waypoint> before = List.copyOf(leg.ahead());
        int end = 0;
        while (end + 1 < before.size() && before.get(end + 1).seg() == before.get(0).seg()) end++;
        leg.failed(r, "a", 0, 0, -40, g, 300);
        assertEquals(1, leg.reports);
        for (int t = 301; t < 600 && leg.pending(); t++) leg.steer(0, 0, -40, 0, 0, 20, r, "a", false, g, t);
        if (leg.active()) {
            List<CoarseRoute.Waypoint> after = leg.ahead();
            for (int i = 1; i <= end + 1 && i < before.size(); i++)
                for (int j = 1; j < after.size(); j++)
                    assertFalse(after.get(j - 1).node() == before.get(i - 1).node() && after.get(j).node() == before.get(i).node(), "reported edge reused at " + i);
        } else assertNotNull(leg.unreachable);
        // 终点挪远：旧路线作废
        leg.steer(0, 0, -40, 60, 0, 20);
        assertFalse(leg.active());
    }

    @Test
    void planCostOnCityScale() {
        // 量：城市那座楼的尺度（175 × 253 实心，绕路 2.2–2.6 倍），起点在南墙外、终点在北边 350 格
        Grid g = new Grid().box(-88, 0, 0, 87, 30, 252, Cell.SOLID);
        g.bound = 600;
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        int[] from = {0, 0, -2}, to = {0, 0, 350};
        long t0 = System.nanoTime();
        CoarseRoute.Plan p = plan(r, g, "a", from, to, 0);
        long cold = System.nanoTime() - t0;
        assertEquals(CoarseRoute.Status.READY, p.status());
        double len = length(p.waypoints());
        // 绕过楼角的任意角度最短 ≈ hypot(89, 1) + 254 + hypot(89, 97) ≈ 475（有斜边后不再是四向的 2 × 88 + 352）
        assertTrue(len > 465, "goes around: " + len);
        t0 = System.nanoTime();
        CoarseRoute r2 = r;
        // 盒子已建：另一军同一题，只剩搜索本身
        CoarseRoute.Plan q = plan(r2, g, "b", from, to, 1000);
        long warm = System.nanoTime() - t0;
        assertEquals(CoarseRoute.Status.READY, q.status());
        System.out.printf("city: length %.0f (straight 352), expanded %d over %d searches, boxes %d, cell reads %d, cold %.1f ms, warm %.1f ms%n",
                len, r.expanded(), r.searches(), r.boxesBuilt(), r.cellReads(), cold / 1e6, warm / 1e6);
    }

    static final io.github.noncontextual.playerecho.brain.data.NavParams NP = new io.github.noncontextual.playerecho.brain.data.NavParams(2000, 200, 4000, 16, 8, 1.5, 3, 16, 6, 60, 6, 60, 6, 32, 4,
            10, 2.0, 2.0, 20, 2.0, 40, 20);

    static List<CoarseRoute.Waypoint> span(List<CoarseRoute.Waypoint> w, int s) {
        int a = -1, b = -1;
        for (int i = 0; i < w.size(); i++) {
            if (w.get(i).seg() == s && a < 0) a = i;
            if (w.get(i).seg() > s) { b = i; break; }
        }
        return w.subList(a, (b < 0 ? w.size() - 1 : b) + 1);
    }

    /** §2.4：同一军同一段的主干路只搜一次；别的军另搜；相邻两段首尾是同一格 */
    @Test
    void trunkSegmentSharedPerArmy() {
        Grid g = wall();
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        List<CoarseRoute.Waypoint> w = plan(r, g, "a", new int[]{0, 0, 0}, new int[]{0, 0, 20}, 0).waypoints();
        assertTrue(w.get(w.size() - 1).seg() >= 2, "route long enough for several segments: " + w.size());
        CoarseTrunk.Got a0 = r.trunk.get("a", span(w, 0), g, NP, 100000);
        assertEquals(CoarseTrunk.Status.READY, a0.status());
        assertTrue(a0.used() > 0);
        CoarseTrunk.Got again = r.trunk.get("a", span(w, 0), g, NP, 100000);
        assertEquals(CoarseTrunk.Status.READY, again.status());
        assertEquals(0, again.used(), "cached");
        assertEquals(1, r.trunk.searches);
        r.trunk.get("b", span(w, 0), g, NP, 100000);
        assertEquals(2, r.trunk.searches, "other army searches its own");
        CoarseTrunk.Got a1 = r.trunk.get("a", span(w, 1), g, NP, 100000);
        assertEquals(CoarseTrunk.Status.READY, a1.status());
        io.github.noncontextual.playerecho.brain.control.nav.Path.Step e = a0.path().last(), s1 = a1.path().get(0);
        assertEquals(List.of(e.x(), e.y(), e.z()), List.of(s1.x(), s1.y(), s1.z()), "segments meet at the same seam cell");
        // 段内方块变了：盒子标脏，主干路重搜
        CoarseRoute.Waypoint mid = span(w, 0).get(1);
        r.grid.blockChanged(mid.x(), mid.y(), mid.z());
        r.trunk.get("a", span(w, 0), g, NP, 100000);
        assertEquals(4, r.trunk.searches, "dirty box invalidates the cached trunk segment");
    }

    /** 并排：开阔地上侧移一格，每步仍可站、相邻两步只差一格，起终点不动 */
    @Test
    void trunkLaneOffset() {
        Grid g = new Grid();
        List<io.github.noncontextual.playerecho.brain.control.nav.Path.Step> st = new java.util.ArrayList<>();
        st.add(new io.github.noncontextual.playerecho.brain.control.nav.Path.Step(0, 0, 0, io.github.noncontextual.playerecho.brain.control.nav.Moves.Kind.START, null));
        for (int x = 1; x <= 20; x++) st.add(new io.github.noncontextual.playerecho.brain.control.nav.Path.Step(x, 0, 0, io.github.noncontextual.playerecho.brain.control.nav.Moves.Kind.WALK, null));
        io.github.noncontextual.playerecho.brain.control.nav.Path t = new io.github.noncontextual.playerecho.brain.control.nav.Path(st, true);
        for (int lane : new int[]{-1, 1}) {
            io.github.noncontextual.playerecho.brain.control.nav.Path o = CoarseTrunk.offset(g, t, lane);
            assertEquals(t.get(0), o.get(0));
            assertEquals(t.last(), o.last());
            int off = 0;
            for (int i = 0; i < o.size(); i++) {
                var s = o.get(i);
                assertTrue(g.standable(s.x(), s.y(), s.z()));
                if (s.z() != 0) off++;
                if (i > 0) assertTrue(Math.abs(s.x() - o.get(i - 1).x()) <= 1 && Math.abs(s.z() - o.get(i - 1).z()) <= 1, "adjacent at " + i);
            }
            assertTrue(off >= 15, "most of the stretch walks one lane over: " + off);
        }
        // 一格宽的走廊（两侧是墙）：不挪
        Grid narrow = new Grid().box(0, 0, 1, 20, 2, 1, Cell.SOLID).box(0, 0, -1, 20, 2, -1, Cell.SOLID);
        assertEquals(t, CoarseTrunk.offset(narrow, t, 1));
    }

    /** §2.5 接入规则：终点在细搜索盒外立即要；盒内则 STALL_TICKS 没近 STALL_GAIN 格才要，近了就重新计时 */
    @Test
    void engageRule() {
        CoarseLeg far = new CoarseLeg();
        assertTrue(far.engage(0, 0, 0, CoarseLeg.FINE_REACH + 1, 0, 0, 0));
        CoarseLeg near = new CoarseLeg();
        assertFalse(near.engage(0, 0, 0, 20, 0, 0, 0));
        assertFalse(near.engage(1, 0, 0, 20, 0, 0, CoarseLeg.STALL_TICKS - 1));
        assertTrue(near.engage(1, 0, 0, 20, 0, 0, CoarseLeg.STALL_TICKS));
        CoarseLeg moving = new CoarseLeg();
        assertFalse(moving.engage(0, 0, 0, 20, 0, 0, 0));
        assertFalse(moving.engage(5, 0, 0, 20, 0, 0, 60));
        assertFalse(moving.engage(5, 0, 0, 20, 0, 0, 60 + CoarseLeg.STALL_TICKS - 1));
        assertTrue(moving.engage(5, 0, 0, 20, 0, 0, 60 + CoarseLeg.STALL_TICKS));
    }

    /** 构造盒 (cx, 0, 0) 内含 3 个独立可站带（y = 0、5、10） */
    private static Grid threeBandBox(int cx) {
        int x0 = cx * CoarseGrid.W, x1 = x0 + CoarseGrid.W - 1;
        return new Grid()
                .box(x0, 4, 0, x1, 4, 7, Cell.SOLID)
                .box(x0, 9, 0, x1, 9, 7, Cell.SOLID);
    }

    /** w5r/fix-coarse-oob：脏盒重建缩容后，过时带号（start / goal / 全填实 0 带）不得抛 AIOOBE / NPE */
    @Test
    void staleBandAfterDirtyBoxShrinkDoesNotThrow() {
        Grid g = threeBandBox(0);
        CoarseRoute r = new CoarseRoute(CoarseRoute.Params.DEFAULT);
        long start = r.anchorAt(g, 2, 10, 2);
        long goal = r.anchorAt(g, 60, 0, 2);
        assertEquals(3, r.grid.box(g, 0, 0, 0).bands);
        assertEquals(3, CoarseGrid.band(start), "top band should be band 3");

        // 拆掉 y = 9 平台并标脏：重建后 bands 从 3 缩成 2（只剩 y=0、y=5），旧带号 3 越界
        g.box(0, 9, 0, 7, 9, 7, Cell.OPEN);
        r.grid.blockChanged(2, 9, 2);

        CoarseRoute.Plan ps = assertDoesNotThrow(() -> r.plan("a", start, goal, 2, 10, 2, 60, 2, g, 1));
        assertEquals(2, r.grid.box(g, 0, 0, 0).bands, "box should have shrunk to 2 bands");
        assertEquals(CoarseRoute.Status.NONE, ps.status());
        assertEquals(CoarseRoute.Reason.NO_START, ps.reason());

        CoarseRoute.Plan pg = assertDoesNotThrow(() -> r.plan("a", goal, start, 60, 0, 2, 2, 2, g, 2));
        assertEquals(CoarseRoute.Status.NONE, pg.status());
        assertEquals(CoarseRoute.Reason.NO_GOAL, pg.reason());

        // 整盒填实成 0 带（DIG，rx == null）：同样不抛 NPE
        g.box(0, 0, 0, 7, 15, 7, Cell.SOLID);
        r.grid.blockChanged(2, 0, 2);
        CoarseRoute.Plan pz = assertDoesNotThrow(() -> r.plan("a", start, goal, 2, 0, 2, 60, 2, g, 3));
        assertEquals(CoarseRoute.Status.NONE, pz.status());
        assertEquals(CoarseRoute.Reason.NO_START, pz.reason());
    }

    /** w5r/fix-coarse-oob：CoarseLeg.pending 缓存了旧带号，脏盒缩容后 steer/poll 自动重锚不崩溃并能算完 */
    @Test
    void coarseLegSteerRecoversWhenPendingBoxShrinks() {
        Grid g = threeBandBox(0).box(8, 9, 0, 15, 9, 7, Cell.SOLID);
        // 预算设小，让第 0 tick 停在 PENDING，CoarseLeg 持有含旧带号 3 的 Pending
        CoarseRoute r = new CoarseRoute(new CoarseRoute.Params(256, 1, 400, 400, 600, 12, 12288));
        CoarseLeg leg = new CoarseLeg();
        assertNull(leg.steer(2, 10, 2, 60, 0, 2, r, "a", false, g, 0));
        assertTrue(leg.pending(), "first tick should leave coarse plan pending");
        assertEquals(3, r.grid.box(g, 0, 0, 0).bands);

        // 地形变化：盒 (0,0,0) 从 3 带缩成 2 带
        // 拆掉 y = 9 平台并标脏：重建后 bands 从 3 缩成 2（只剩 y=0、y=5），旧带号 3 越界
        g.box(0, 9, 0, 7, 9, 7, Cell.OPEN);
        r.grid.blockChanged(2, 9, 2);

        // 后续 tick 轮询：不得抛 AIOOBE，且重锚后最终完成规划
        for (int t = 1; t < 200; t++) {
            final int tick = t;
            assertDoesNotThrow(() -> leg.steer(2, 0, 2, 60, 0, 2, r, "a", false, g, tick));
            if (leg.active()) break;
        }
        assertTrue(leg.active(), "CoarseLeg should recover and finish planning after box shrink");
        assertFalse(leg.pending());

        // clear() 彻底清掉挂起态与路线（供 Navigator.clearCoarse / SoldierHost.rebuilt 复用）
        leg.clear();
        assertFalse(leg.active());
        assertFalse(leg.pending());
        assertFalse(leg.walkOnly());
    }

    /** w5r/fix-coarse-oob：跨 tick 搜索 open 表中含中间盒旧带号，该盒标脏缩容后继续展开不得抛 AIOOBE */
    @Test
    void inFlightSearchSurvivesDirtyIntermediateBoxShrink() {
        Grid g = threeBandBox(1);
        // 盒 (1,0,0) 上 y=10 带与起点连通
        g.box(0, 9, 0, 7, 9, 7, Cell.SOLID);
        CoarseRoute r = new CoarseRoute(new CoarseRoute.Params(256, 1, 400, 400, 600, 12, 12288));
        long start = r.anchorAt(g, 2, 10, 2);
        long goal = r.anchorAt(g, 60, 0, 2);
        assertEquals(CoarseRoute.Status.PENDING, r.plan("a", start, goal, 2, 10, 2, 60, 2, g, 0).status());
        // 推进 1 tick 让盒 (1,0,0) 的带 3 进 open
        r.plan("a", start, goal, 2, 10, 2, 60, 2, g, 1);
        assertEquals(3, r.grid.box(g, 1, 0, 0).bands);

        // 拆掉中间盒 (1,0,0) 的 y = 9 平台并标脏，缩容成 2 带
        g.box(8, 9, 0, 15, 9, 7, Cell.OPEN);
        r.grid.blockChanged(10, 9, 2);

        for (int t = 2; t < 200; t++) {
            final int tick = t;
            CoarseRoute.Plan p = assertDoesNotThrow(() -> r.plan("a", start, goal, 2, 10, 2, 60, 2, g, tick));
            if (p.status() != CoarseRoute.Status.PENDING && p.status() != CoarseRoute.Status.UNEVALUATED) break;
        }
    }
}
