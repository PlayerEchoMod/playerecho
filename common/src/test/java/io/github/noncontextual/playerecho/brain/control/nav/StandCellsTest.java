package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 跟随站格（StandCells，docs/design/stand_cells.md）：一兵一格、有地方就隔开、旧格不换、站不下排到足迹上、到不了换格 */
class StandCellsTest {
    private static List<StandCells.Member> members(int n, double x, double z) {
        List<StandCells.Member> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new StandCells.Member(new UUID(7, i), x + (i % 5) * 0.3, 0, z + (i / 5) * 0.3, 5));
        return out;
    }

    private static List<StandCells.Cand> flat(PathSearchTest.Grid g, double x, double z, StandCells.Safe safe) {
        long seed = Moves.pack((int) Math.floor(x), StandCells.feet(g, x, 0, z, 3), (int) Math.floor(z));
        List<StandCells.Cand> out = new ArrayList<>();
        for (StandCells.Cand c : StandCells.flood(g, new long[]{seed}, new double[]{0}, StandCells.RADIUS, -1, x, z, HoldCells.MAX_CELLS, safe))
            if (c.safe() && !(c.x() == (int) Math.floor(x) && c.z() == (int) Math.floor(z))) out.add(c);
        return out;
    }

    private static void distinct(StandCells s, List<StandCells.Member> ms) {
        Set<Long> cols = new HashSet<>();
        for (StandCells.Member m : ms) {
            StandCells.Slot c = s.of(m.id());
            if (c != null) assertTrue(cols.add(StandCells.col(c.x(), c.z())), "two soldiers in one cell " + c);
        }
    }

    private static double minGap(StandCells s, List<StandCells.Member> ms) {
        double best = Double.POSITIVE_INFINITY;
        for (StandCells.Member a : ms) for (StandCells.Member b : ms) {
            StandCells.Slot p = s.of(a.id()), q = s.of(b.id());
            if (a == b || p == null || q == null) continue;
            best = Math.min(best, Math.hypot(p.x() - q.x(), p.z() - q.z()));
        }
        return best;
    }

    @Test
    void flatGroundGivesEveryoneACellWithAGap() {
        var g = new PathSearchTest.Grid();
        var field = flat(g, 0.5, 0.5, (x, f, z) -> true);
        var ms = members(30, 8, 0);
        StandCells s = new StandCells();
        s.assign(0, false, field, List.of(), ms);
        assertEquals(30, s.owners());
        assertEquals(2.0, s.spacing(), 1e-9);
        assertTrue(minGap(s, ms) >= 2.0 - 1e-9);
        distinct(s, ms);
        assertFalse(s.shortOfRoom());
    }

    @Test
    void edgeCellsNeverGivenAndOverflowQueuesOnTheTrail() {
        // 5 × 5 台面（脚高 5），周围是深坑；只有中间 3 × 3 过落点检查。足迹 = 一条往东的 1 格宽路
        var g = new PathSearchTest.Grid();
        g.box(-30, -10, -30, 30, -1, 30, Cell.OPEN);
        g.box(-2, 0, -2, 2, 4, 2, Cell.SOLID);
        g.box(3, 4, 0, 20, 4, 0, Cell.SOLID);
        long seed = Moves.pack(0, 5, 0);
        List<StandCells.Cand> field = new ArrayList<>();
        for (StandCells.Cand c : StandCells.flood(g, new long[]{seed}, new double[]{0}, StandCells.RADIUS, -1, 0.5, 0.5, HoldCells.MAX_CELLS,
                (x, f, z) -> Math.abs(x) <= 1 && Math.abs(z) <= 1))
            if (c.safe() && !(c.x() == 0 && c.z() == 0)) field.add(c);
        assertEquals(8, field.size());
        long[] trail = new long[18];
        double[] keys = new double[18];
        for (int i = 0; i < 18; i++) {
            trail[i] = Moves.pack(20 - i, 5, 0);
            keys[i] = i;
        }
        var queue = StandCells.flood(g, trail, keys, 0, 0, 0.5, 0.5, HoldCells.MAX_CELLS, (x, f, z) -> true);
        assertEquals(18, queue.size());
        var ms = members(20, 0, 0);
        StandCells s = new StandCells();
        s.assign(0, false, field, queue, ms);
        distinct(s, ms);
        assertEquals(8, s.fieldSlots());
        assertEquals(20, s.owners());
        assertTrue(s.shortOfRoom());
        for (StandCells.Member m : ms) {
            StandCells.Slot c = s.of(m.id());
            assertTrue(c.queue() ? c.z() == 0 && c.x() >= 3 : Math.abs(c.x()) <= 1 && Math.abs(c.z()) <= 1, "edge cell given: " + c);
        }
    }

    @Test
    void ownershipStaysWhileValid() {
        var g = new PathSearchTest.Grid();
        var ms = members(40, 0, 0);
        StandCells s = new StandCells();
        s.assign(0, false, flat(g, 0.5, 0.5, (x, f, z) -> true), List.of(), ms);
        Map<UUID, StandCells.Slot> before = new HashMap<>();
        for (StandCells.Member m : ms) before.put(m.id(), s.of(m.id()));
        // 兵都走到了自己的格上；首领在站定点 2 格内挪了一下：表换了中心，旧格大多仍在表里，谁都不换
        List<StandCells.Member> moved = new ArrayList<>();
        for (StandCells.Member m : ms) moved.add(new StandCells.Member(m.id(), before.get(m.id()).x() + 0.6, 0, before.get(m.id()).z() + 0.4, m.pref()));
        s.assign(20, false, flat(g, 1.5, 1.5, (x, f, z) -> true), List.of(), moved);
        int same = 0;
        for (StandCells.Member m : ms) if (before.get(m.id()).equals(s.of(m.id()))) same++;
        assertTrue(same >= 38, "reshuffled: " + same);
        distinct(s, moved);
    }

    @Test
    void unreachableCellIsReplacedThenGivenUp() {
        var g = new PathSearchTest.Grid();
        var field = flat(g, 0.5, 0.5, (x, f, z) -> true);
        var ms = members(3, 4, 0);
        StandCells s = new StandCells();
        s.assign(0, false, field, List.of(), ms);
        UUID a = ms.get(0).id();
        StandCells.Slot first = s.of(a);
        s.unreachable(a, 10);
        assertNull(s.of(a));
        s.assign(11, false, field, List.of(), ms);
        assertNotNull(s.of(a));
        assertNotEquals(first, s.of(a));
        s.unreachable(a, 20);
        s.assign(21, false, field, List.of(), ms);
        s.unreachable(a, 30);
        s.assign(31, false, field, List.of(), ms);
        assertNull(s.of(a), "third ban within the window: no cell for a while");
        s.assign(31 + StandCells.CELLLESS + 1, false, field, List.of(), ms);
        assertNotNull(s.of(a));
    }

    @Test
    void marchFollowsTheTrailForward() {
        // 平地上首领往东走：足迹带在首领身后，兵按足迹序从前往后排，首领再往前走 10 格，所有兵的格都往前挪
        var g = new PathSearchTest.Grid();
        var ms = members(12, -20, 0);
        StandCells s = new StandCells();
        s.assign(0, true, strip(g, 0), List.of(), ms);
        assertEquals(12, s.owners());
        distinct(s, ms);
        double before = 0;
        for (StandCells.Member m : ms) before += s.of(m.id()).x();
        s.assign(10, true, strip(g, 10), List.of(), ms);
        double after = 0;
        for (StandCells.Member m : ms) {
            after += s.of(m.id()).x();
            assertTrue(s.of(m.id()).x() <= 10, "ahead of the leader");
        }
        assertTrue(after - before > 12 * 5, "column did not advance: " + before + " -> " + after);
    }

    private static List<StandCells.Cand> strip(PathSearchTest.Grid g, int leaderX) {
        long[] seeds = new long[40];
        double[] keys = new double[40];
        for (int i = 0; i < 40; i++) {
            seeds[i] = Moves.pack(leaderX - 2 - i, 0, 0);
            keys[i] = i;
        }
        return StandCells.behind(StandCells.flood(g, seeds, keys, 0, StandCells.LATERAL, leaderX + 0.5, 0.5, HoldCells.MAX_CELLS, (x, f, z) -> true), leaderX + 0.5, 0.5, 1, 0);
    }

    /** 性质：随机加入 / 离开 / 首领挪动 / 台面变化 / 到不了，任何时刻没有两人一格；没有封禁时分到的格数 = min(人数, 站格 + 排队格) */
    @Test
    void randomSequencesNeverDoubleBook() {
        Random r = new Random(11);
        var g = new PathSearchTest.Grid();
        for (int run = 0; run < 200; run++) {
            StandCells s = new StandCells();
            List<StandCells.Member> ms = new ArrayList<>();
            int nextId = 0;
            boolean banned = false;
            for (int step = 0; step < 30; step++) {
                int op = r.nextInt(5);
                if (op == 0 || ms.isEmpty()) for (int k = r.nextInt(8); k >= 0; k--)
                    ms.add(new StandCells.Member(new UUID(run, nextId++), r.nextInt(30) - 15, 0, r.nextInt(30) - 15, 2 + r.nextDouble() * 8));
                else if (op == 1) ms.remove(r.nextInt(ms.size()));
                else if (op == 2) {
                    s.unreachable(ms.get(r.nextInt(ms.size())).id(), step * 10L);
                    banned = true;
                }
                double cx = r.nextInt(6) + 0.5, cz = r.nextInt(6) + 0.5;
                int lim = r.nextInt(3);
                var field = flat(g, cx, cz, (x, f, z) -> lim == 0 || Math.abs(x - cx) + Math.abs(z - cz) < 3 + 3 * lim);
                List<StandCells.Cand> queue = new ArrayList<>();
                if (r.nextBoolean()) for (StandCells.Cand c : strip(g, 30)) if (c.z() == 0) queue.add(c);
                boolean march = r.nextInt(4) == 0;
                s.assign(step * 10L, march, field, march ? List.of() : queue, ms);
                distinct(s, ms);
                Set<Long> cols = new HashSet<>();
                for (StandCells.Cand c : field) cols.add(StandCells.col(c.x(), c.z()));
                int room = cols.size();
                if (!march) for (StandCells.Cand c : queue) if (cols.add(StandCells.col(c.x(), c.z()))) room++;
                if (!banned) assertEquals(Math.min(ms.size(), room), s.owners(), "run " + run + " step " + step);
            }
        }
    }

    /** 换间距档不挤走站好的兵：30 人站满 7 × 7 安全区（只够 1.0 档）以后台面长成 25 × 25（够 2.0 档），站在自己格上的兵一个都不换（审查 11-15：换档时旧格按新档重查、被挤走） */
    @Test
    void tierChangeKeepsSettledOwners() {
        var g = new PathSearchTest.Grid();
        var small = flat(g, 0.5, 0.5, (x, f, z) -> Math.abs(x) <= 3 && Math.abs(z) <= 3);
        var ms = members(30, 0, 0);
        StandCells s = new StandCells();
        s.assign(0, false, small, List.of(), ms);
        assertEquals(30, s.owners());
        List<StandCells.Member> on = new ArrayList<>();
        for (StandCells.Member m : ms) on.add(new StandCells.Member(m.id(), s.of(m.id()).x() + 0.5, 0, s.of(m.id()).z() + 0.5, m.pref()));
        Map<UUID, StandCells.Slot> before = new HashMap<>();
        for (StandCells.Member m : on) before.put(m.id(), s.of(m.id()));
        // 5 名走了、台面变大：留下的人里没挤在相邻格上的都还在原格；挤着的（与别人 4 邻）可以换出去，最多每一对动一个
        List<StandCells.Member> left = on.subList(5, 30);
        Set<Long> cols = new HashSet<>();
        for (StandCells.Member m : left) cols.add(StandCells.col(before.get(m.id()).x(), before.get(m.id()).z()));
        s.assign(20, false, flat(g, 0.5, 0.5, (x, f, z) -> true), List.of(), left);
        int moved = 0, squeezed = 0;
        for (StandCells.Member m : left) {
            StandCells.Slot c = before.get(m.id());
            boolean adj = false;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) adj |= cols.contains(StandCells.col(c.x() + d[0], c.z() + d[1]));
            if (adj) squeezed++;
            if (!c.equals(s.of(m.id()))) {
                moved++;
                assertTrue(adj, "a settled owner with no adjacent neighbour moved: " + c + " -> " + s.of(m.id()));
            }
        }
        assertTrue(squeezed == 0 || moved < squeezed, "moved " + moved + " of " + squeezed + " squeezed");
        distinct(s, left);
        // 兵都走到新格上再分：几次之内不再有人动（挤着的换开了，或台面上没有斜邻以上的空格了）
        boolean still = false;
        for (int k = 0; k < 5 && !still; k++) {
            List<StandCells.Member> on2 = new ArrayList<>();
            for (StandCells.Member m : left) on2.add(new StandCells.Member(m.id(), s.of(m.id()).x() + 0.5, 0, s.of(m.id()).z() + 0.5, m.pref()));
            Map<UUID, StandCells.Slot> mid = new HashMap<>();
            for (StandCells.Member m : on2) mid.put(m.id(), s.of(m.id()));
            s.assign(40 + k, false, flat(g, 0.5, 0.5, (x, f, z) -> true), List.of(), on2);
            still = true;
            for (StandCells.Member m : on2) still &= mid.get(m.id()).equals(s.of(m.id()));
        }
        assertTrue(still, "owners kept moving");
    }

    /** 首领小范围走动（&lt; 站定半径）不换站定点也不进行军；走出偏好距离才行军；停下在脚下站定；走 3 格就停 = 直接换站定点，不经过行军 */
    @Test
    void leaderSmallMovesKeepTheSettlePoint() {
        StandCells.Motion mo = new StandCells.Motion();
        double x = 0.5;
        mo.step(x, 0.5, 64, true);
        long s0 = mo.settle();
        assertNotEquals(Long.MIN_VALUE, s0);
        // 挪 2 格（20 tick 走完）再停 40 tick
        for (int t = 0; t < 20; t++) assertFalse(mo.step(x += 0.1, 0.5, 64, true), "small step changed state at " + t);
        for (int t = 0; t < 40; t++) assertFalse(mo.step(x, 0.5, 64, true));
        assertFalse(mo.march());
        assertEquals(s0, mo.settle());
        // 往前走 3 格就停：不进行军，停下后在脚下换站定点
        for (int t = 0; t < 14; t++) {
            mo.step(x += 0.216, 0.5, 64, true);
            assertFalse(mo.march(), "3-block step entered march");
        }
        for (int t = 0; t < 30; t++) mo.step(x, 0.5, 64, true);
        assertFalse(mo.march());
        assertNotEquals(s0, mo.settle());
        assertEquals((int) Math.floor(x), Moves.unpackX(mo.settle()));
        // 一直往前走：离站定点超过 MARCH_R 进行军，停下 MOVING_T tick 内回到站定
        boolean marched = false;
        for (int t = 0; t < 100; t++) {
            mo.step(x += 0.216, 0.5, 64, true);
            marched |= mo.march();
        }
        assertTrue(marched);
        for (int t = 0; t <= StandCells.Motion.STOP_T + 1; t++) mo.step(x, 0.5, 64, true);
        assertFalse(mo.march());
        assertEquals((int) Math.floor(x), Moves.unpackX(mo.settle()));
    }

    /** 代价：300 名兵、首领站在平地（候选约 450 格）从头分一次，与站好以后再分一次（全部留格，不扫候选格）；只是上限护栏，数字进设计稿 */
    @Test
    void assignCostAt300Soldiers() {
        var g = new PathSearchTest.Grid();
        var field = flat(g, 0.5, 0.5, (x, f, z) -> true);
        Random r = new Random(5);
        List<StandCells.Member> ms = new ArrayList<>();
        for (int i = 0; i < 300; i++) ms.add(new StandCells.Member(new UUID(9, i), r.nextInt(40) - 20, 0, r.nextInt(40) - 20, 2 + Math.exp(Math.log(3.2) + 0.55 * r.nextGaussian())));
        StandCells s = new StandCells();
        for (int k = 0; k < 5; k++) s.assign(k, false, field, List.of(), ms);
        // 先热身从头分的那条路（JIT），再量
        for (int k = 0; k < 20; k++) new StandCells().assign(0, false, field, List.of(), ms);
        // 量 5 轮、取最快一轮：门限量的是算法的耗时，GC 停顿与并行测试抢 CPU 只会拉长个别轮
        int reps = 20, rounds = 5;
        double fresh = Double.MAX_VALUE, steady = Double.MAX_VALUE;
        for (int round = 0; round < rounds; round++) {
            long t0 = System.nanoTime();
            for (int k = 0; k < reps; k++) new StandCells().assign(0, false, field, List.of(), ms);
            fresh = Math.min(fresh, (System.nanoTime() - t0) / 1e6 / reps);
        }
        List<StandCells.Member> on = new ArrayList<>();
        for (StandCells.Member m : ms) {
            StandCells.Slot c = s.of(m.id());
            on.add(c == null ? m : new StandCells.Member(m.id(), c.x() + 0.5, 0, c.z() + 0.5, m.pref()));
        }
        s.assign(10, false, field, List.of(), on);
        int tick = 11;
        for (int round = 0; round < rounds; round++) {
            long t0 = System.nanoTime();
            for (int k = 0; k < reps; k++) s.assign(tick++, false, field, List.of(), on);
            steady = Math.min(steady, (System.nanoTime() - t0) / 1e6 / reps);
        }
        System.out.printf("StandCells 300 soldiers, %d cands: fresh %.2f ms, steady %.2f ms (kept %d, scans %d)%n", field.size(), fresh, steady, s.keptLast(), s.scans());
        assertEquals(s.owners(), s.keptLast());
        assertTrue(fresh < 40, "fresh assignment " + fresh + " ms");
        assertTrue(steady < 5, "steady assignment " + steady + " ms");
    }

    /** 行军完了站定：行军带上的格不当旧格留（按偏好重挑），不会整队挤在首领身后 */
    @Test
    void marchCellsAreNotKeptWhenSettling() {
        var g = new PathSearchTest.Grid();
        var ms = members(12, -20, 0);
        StandCells s = new StandCells();
        s.assign(0, true, strip(g, 0), List.of(), ms);
        List<StandCells.Member> on = new ArrayList<>();
        for (StandCells.Member m : ms) {
            assertEquals(StandCells.Kind.MARCH, s.of(m.id()).kind());
            on.add(new StandCells.Member(m.id(), s.of(m.id()).x() + 0.5, 0, s.of(m.id()).z() + 0.5, m.pref()));
        }
        s.assign(10, false, true, flat(g, 0.5, 0.5, (x, f, z) -> true), List.of(), on);
        assertEquals(0, s.keptLast());
        for (StandCells.Member m : on) assertEquals(StandCells.Kind.STAND, s.of(m.id()).kind());
    }
}
