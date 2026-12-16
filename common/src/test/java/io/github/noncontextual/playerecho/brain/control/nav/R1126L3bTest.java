package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearchTest.Grid;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** R1126 L3b（docs/waves/R1126.md）：H9 两格宽水柱半中间的岸 */
class R1126L3bTest {
    /** 两格宽的水柱 x 0..1、z 0、y 0..20；只有 x −1 那边 y 8 有一格岸（贴着 x 0 那一列），顶上 y 21 起是空气 */
    static Grid wideColumn() {
        return new Grid().box(-3, -1, -3, 4, 20, 3, Cell.SOLID).box(0, 0, 0, 1, 20, 0, Cell.WATER)
                .box(-2, 8, 0, -1, 9, 0, Cell.OPEN).box(-3, 21, -3, 4, 26, 3, Cell.OPEN);
    }

    @Test
    void theFarColumnSeesTheSideBankOneSwimAcross() {
        Grid g = wideColumn();
        WaterExit.Exit e = WaterExit.plan(g, 1, 3, 0, -6, 8, 0, WaterExitTest.FLOATER);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.BANK, e.kind(), e.toString());
        assertEquals(-1, e.x());
        assertEquals(8, e.y(), "the side bank 5 up and one across, not the top");
        assertEquals(Moves.pack(0, 8, 0), e.approach(), "approach from the column next to the bank");
        assertEquals(6 * Moves.SWIM, e.swim(), 1e-9, "5 up + 1 across");
        assertTrue(WaterExit.valid(g, e, WaterExitTest.FLOATER));
    }

    @Test
    void theNearColumnStillTakesItsOwnSide() {
        WaterExit.Exit e = WaterExit.plan(wideColumn(), 0, 3, 0, -6, 8, 0, WaterExitTest.FLOATER);
        assertNotNull(e);
        assertEquals(Moves.pack(0, 8, 0), e.approach());
        assertEquals(5 * Moves.SWIM, e.swim(), 1e-9);
    }

    @Test
    void reflexEscapeFromTheFarColumnTakesTheSideBankAcross() {
        // SwimControl.escapeRoute 的调法：目标 = 自己、气 0（只要 AIR）
        WaterExit.Exit e = WaterExit.plan(wideColumn(), 1, 3, 0, 1, 3, 0, new WaterExit.Caps(false, Moves.SWIM, 0, 0, 0, false), 16, 256);
        assertNotNull(e);
        assertEquals(WaterExit.Kind.AIR, e.kind(), e.toString());
        assertEquals(8, e.y(), "5 up and one across, not 17 up to the top");
        assertEquals(6 * Moves.SWIM, e.score(), 1e-9);
        assertEquals(Moves.pack(0, 8, 0), e.approach());
    }

    @Test
    void aBankHighAboveTheGoalCountsTheWayDown() {
        // 目标在岸下 15 格：直线走到头还高 15 格，按爬 12 格计（DROP_OK 3 格以内算跳得下去）
        Grid flat = new Grid().box(-20, -1, -20, 20, -1, 20, Cell.SOLID);
        double near = WaterExit.onward(flat, WaterExitTest.FLOATER, 0, 0, 0, 8, -2, 0, Double.POSITIVE_INFINITY);
        double far = WaterExit.onward(flat, WaterExitTest.FLOATER, 0, 0, 0, 8, -15, 0, Double.POSITIVE_INFINITY);
        assertEquals(12 * WaterExit.CLIMB, far - near, 1e-9);
    }

    /** GameTest ac_r1126_column_exit 的地形：石块到 y 26，水柱 x 20..21、z 20、y 2..26；西隧道 x 8..19、y 12..13；东死胡同 x 22..25、y 16..17 */
    static Grid gtColumn() {
        return new Grid().box(4, 1, 4, 40, 26, 40, Cell.SOLID).box(20, 2, 20, 21, 26, 20, Cell.WATER)
                .box(8, 12, 20, 19, 13, 20, Cell.OPEN).box(22, 16, 20, 25, 17, 20, Cell.OPEN);
    }

    @Test
    void bothColumnsOfTheGameTestColumnTakeTheWestTunnel() {
        for (WaterExit.Caps c : new WaterExit.Caps[]{WaterExitTest.FLOATER, WaterExitTest.DIVER})
            for (int x : new int[]{20, 21}) for (int y : new int[]{4, 8}) {
                WaterExit.Exit e = WaterExit.plan(gtColumn(), x, y, 20, 9, 12, 20, c);
                assertNotNull(e);
                assertEquals(Moves.pack(19, 12, 20), e.stand(), "x " + x + " y " + y + " diver " + c.diver() + ": " + e);
            }
    }

    @Test
    void aQueuedTunnelDoesNotMakeTheDeadEndLookCheap() {
        // 东边死胡同的直线穿过实心石头：onward 不再按「往下 4 格有可站格」当成走得过去
        double dead = WaterExit.onward(gtColumn(), WaterExitTest.FLOATER, 22, 16, 20, 9, 12, 20, Double.POSITIVE_INFINITY);
        double tunnel = WaterExit.onward(gtColumn(), WaterExitTest.FLOATER, 19, 12, 20, 9, 12, 20, Double.POSITIVE_INFINITY);
        assertTrue(dead > tunnel + 10 * WaterExit.BLOCKED, "dead end " + dead + " vs tunnel " + tunnel);
    }
}
