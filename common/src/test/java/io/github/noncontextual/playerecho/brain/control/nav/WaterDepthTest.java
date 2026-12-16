package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearchTest.Grid;
import io.github.noncontextual.playerecho.brain.control.route.WaterDepth;
import io.github.noncontextual.playerecho.brain.control.route.WaterDepth.Depth;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** route/WaterDepth 在 nav 包里测：PathSearchTest.Grid 是包内夹具 */
class WaterDepthTest {
    /** 底 y 0..3 实心；x 0 一格深（水 y 4）、x 2 两格深（水 y 3..4 挖进底里）、x 4 含水半砖（WATER | LOW）在 y 4 */
    static Grid pool() {
        return new Grid().box(-2, 0, -2, 6, 3, 2, Cell.SOLID)
                .set(0, 4, 0, Cell.WATER)
                .set(2, 3, 0, Cell.WATER).set(2, 4, 0, Cell.WATER)
                .set(4, 4, 0, Cell.WATER | Cell.LOW);
    }

    @Test
    void classifiesTheColumn() {
        Grid g = pool();
        assertEquals(Depth.DRY, WaterDepth.of(g, -1, 4, 0));
        assertEquals(Depth.SHALLOW, WaterDepth.of(g, 0, 4, 0));
        assertEquals(Depth.SWIM, WaterDepth.of(g, 2, 4, 0), "water under the feet: no floor");
        assertEquals(Depth.DEEP, WaterDepth.of(g, 2, 3, 0), "on the pit floor, head in the water");
    }

    @Test
    void deepMeansHeadUnderOnTheFloor() {
        Grid g = new Grid().box(-2, 0, -2, 2, 3, 2, Cell.SOLID).set(0, 4, 0, Cell.WATER).set(0, 5, 0, Cell.WATER);
        assertEquals(Depth.DEEP, WaterDepth.of(g, 0, 4, 0));
        assertTrue(WaterDepth.headUnder(g, 0, 4, 0));
        assertEquals(Depth.SWIM, WaterDepth.of(g, 0, 5, 0));
        assertFalse(WaterDepth.headUnder(g, 0, 5, 0), "top water cell, air above");
    }

    /**
     * 11-20 裁决前后：含水半砖（WATER | LOW）以前在出水 / 目的地 / 站位检查里算水，现在和 SwimControl 一样不算（站得上去）。
     * 普通水格前后一样
     */
    @Test
    void lowWaterloggedCellIsNotWater() {
        Grid g = pool();
        assertEquals(Depth.DRY, WaterDepth.of(g, 4, 4, 0), "a waterlogged slab is not a swim cell (before: SHALLOW)");
        Grid slabOverWater = new Grid().box(-2, 0, -2, 2, 2, 2, Cell.SOLID).set(0, 3, 0, Cell.WATER).set(0, 4, 0, Cell.WATER | Cell.LOW).set(0, 5, 0, Cell.WATER);
        assertTrue(oldHeadUnder(slabOverWater, 0, 4, 0), "before: feet in the slab cell counted as head under");
        assertFalse(WaterExit.headUnder(slabOverWater, 0, 4, 0), "after: the slab is not a swim cell");
    }

    /** 不含 LOW 格时与改前 WaterExit.headUnder / deepAt、SwimControl.standsOut 的原式逐格一致 */
    @Test
    void plainWaterSameAsTheOldFormulas() {
        Grid g = new Grid().box(-6, 0, -6, 6, 4, 6, Cell.SOLID).box(-3, 2, -3, 3, 4, 3, Cell.WATER).set(0, 2, 0, Cell.SOLID)
                .box(-1, 5, -1, 1, 6, 1, Cell.WATER);
        for (int x = -5; x <= 5; x++) for (int y = 0; y <= 8; y++) for (int z = -5; z <= 5; z++) {
            assertEquals(oldHeadUnder(g, x, y, z), WaterExit.headUnder(g, x, y, z));
            assertEquals(oldDeepAt(g, x, y, z), WaterExit.deepAt(g, x, y, z));
            boolean oldStandsOut = !SwimSurface.swimCell(g, x, y, z)
                    || !SwimSurface.swimCell(g, x, y - 1, z) && !Cell.has(g.cell(x, y + 1, z), Cell.WATER);
            Depth d = WaterDepth.of(g, x, y, z);
            assertEquals(oldStandsOut, d == Depth.DRY || d == Depth.SHALLOW, "SwimControl.standsOut at " + x + "," + y + "," + z);
        }
    }

    private static boolean oldHeadUnder(BlockGrid g, int x, int y, int z) {
        return Cell.has(g.cell(x, y, z), Cell.WATER) && Cell.has(g.cell(x, y + 1, z), Cell.WATER);
    }

    private static int oldDeepAt(BlockGrid g, int x, int y, int z) {
        for (int k = -1; k <= 4; k++) {
            int c = g.cell(x, y - k, z);
            if (Cell.has(c, Cell.WATER)) return Cell.has(g.cell(x, y - k - 1, z), Cell.WATER) ? y - k : Integer.MIN_VALUE;
            if (g.standable(x, y - k, z)) return Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }
}
