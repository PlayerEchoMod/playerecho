package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** AC-END-14 单元：记得的落脚点（design/end_campaign.md §2.3）的去重、容量、维度与够不够得着 */
class FootholdsTest {
    @Test void observedSupportFollowsTheSameDimensionCellAgeAndForgetRules() {
        Footholds f = new Footholds();
        var support = new DiveCut.Support("end", List.of(new DiveCut.Top(7, 8, 15, 16, 50)));
        f.record("end", 7, 50, 15, 10, true, support);
        var spot = f.recent("end", 10, 100).getFirst();
        assertSame(support, spot.support());
        assertTrue(spot.support().touches(new Vec3(7.5, 50, 15.5), 50));
        f.record("nether", 7, 50, 15, 10, true, support);
        assertEquals(DiveCut.Support.UNKNOWN, f.recent("nether", 10, 100).getFirst().support());
        f.record("end", 6, 50, 14, 11, true, support);
        assertEquals(DiveCut.Support.UNKNOWN, f.recent("end", 11, 100).getFirst().support(), "new coarse-cell identity must not retain an old shape");
        assertTrue(f.recent("end", 112, 100).isEmpty());
        f.forget(f.recent("end", 11, 100).getFirst());
        assertTrue(f.recent("end", 11, 100).isEmpty());
    }

    @Test
    void coarseCellsDedupeAndKeepNewest() {
        Footholds f = new Footholds();
        f.record("end", 100, 49, 0, 10, true);
        f.record("end", 101, 49, 1, 20, true);
        assertEquals(1, f.size(), "same 4x4 cell, same y");
        Footholds.Spot s = f.recent("end", 20, 100).get(0);
        assertEquals(101, s.x());
        assertEquals(20, s.tick());
        f.record("end", 104, 49, 0, 30, true);
        f.record("end", 100, 50, 0, 31, true);
        assertEquals(3, f.size(), "next cell and next y are separate");
        assertTrue(f.recent("overworld", 31, 100).isEmpty());
        assertEquals(1, f.recent("end", 131, 100).size(), "older than maxAge dropped");
    }

    @Test
    void capsSeparatelyStoodAndSeen() {
        Footholds f = new Footholds();
        f.record("end", 0, 49, 0, 0, true);
        for (int i = 1; i <= 100; i++) f.record("end", i * Footholds.CELL, 10, 0, i, false);
        List<Footholds.Spot> r = f.recent("end", 100, 1000);
        assertEquals(1 + Footholds.SEEN_CAP, r.size());
        assertTrue(r.stream().anyMatch(s -> s.stood() && s.x() == 0), "a flood of seen cells does not evict a stood one");
        for (int i = 0; i < Footholds.CAP + 5; i++) f.record("end", i * Footholds.CELL, 60, 0, 200 + i, true);
        assertEquals(Footholds.CAP, f.recent("end", 300, 1000).stream().filter(Footholds.Spot::stood).count());
        // 站过的粗格不被"看见过"覆盖
        int x = (Footholds.CAP + 4) * Footholds.CELL;
        f.record("end", x, 60, 0, 400, false);
        assertTrue(f.recent("end", 400, 1000).stream().filter(s -> s.x() == x && s.y() == 60).allMatch(Footholds.Spot::stood));
        Footholds.Spot gone = f.recent("end", 400, 1000).get(0);
        f.forget(gone);
        assertFalse(f.recent("end", 400, 1000).contains(gone));
    }

    @Test
    void reachByRocketsAndGlide() {
        // 42 格外、同高：滑不过去，烟花 8 发够、0 发不够
        assertTrue(Ballistics.glideReach(42, 0, 8, 1));
        assertFalse(Ballistics.glideReach(42, 0, 0, 1));
        // 比落点高 12 格、水平 40 格内不放烟花也滑得过去
        assertTrue(Ballistics.glideReach(40, -12, 0, 1));
        assertFalse(Ballistics.glideReach(60, -12, 0, 1));
        // 背离速度 1.5 格 / tick 在 8 tick 里多走约 8.6 格；朝着落点飞的不算
        assertEquals(1.5 * (1 - Math.pow(0.91, 8)) / 0.09, Ballistics.driftAway(1.5, 8), 1e-9);
        assertEquals(0, Ballistics.driftAway(-1.5, 8));
    }
}
