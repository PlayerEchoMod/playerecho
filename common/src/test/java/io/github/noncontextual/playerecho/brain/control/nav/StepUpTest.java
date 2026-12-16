package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** research/airborne：直走段前方一级台阶的提前起跳 */
class StepUpTest {
    /** 疾跑满速（摩擦后 0.156）跳 1 格：第 1、2 tick 脚还低于 1（0.42、0.75），水平约 0.48 + 0.29；走路（0.12）约 0.22 + 0.14 */
    @Test
    void runBelowMatchesVanillaKinematics() {
        assertEquals(0.773, StepUp.runBelow(0.1563, true, 1.0), 0.01);
        assertEquals(0.357, StepUp.runBelow(0.1203, false, 1.0), 0.01);
        assertEquals(0.4837, StepUp.runBelow(0.1563, true, 0.7), 0.01, "0.7 高：第 2 tick 就过了");
        assertEquals(Double.POSITIVE_INFINITY, StepUp.runBelow(0.1563, true, 1.5), "跳不到 1.5");
    }

    /** 台阶在 x = 3 起（正面 x = 3.0）；人在 x 处，身体前沿 x + 0.3 */
    private static PathSearchTest.Grid step() {
        return new PathSearchTest.Grid().box(3, 0, -3, 10, 0, 3, Cell.SOLID);
    }

    @Test
    void sprintJumpsBeforeTheFace() {
        PathSearchTest.Grid g = step();
        // 疾跑：前沿离正面 ≤ 0.77 + 0.28 ≈ 1.06 就跳
        assertTrue(StepUp.jumpNow(g, 1.75, 0, 0.5, 1, 0, 0.1563, true, 20), "前沿离正面 0.95");
        assertFalse(StepUp.jumpNow(g, 1.5, 0, 0.5, 1, 0, 0.1563, true, 20), "前沿离正面 1.2：再跑一 tick");
        // 走路：≤ 0.36 + 0.22 ≈ 0.58
        assertFalse(StepUp.jumpNow(g, 1.9, 0, 0.5, 1, 0, 0.1203, false, 20), "走路前沿离正面 0.8");
        assertTrue(StepUp.jumpNow(g, 2.2, 0, 0.5, 1, 0, 0.1203, false, 20), "走路前沿离正面 0.5");
        // 贴着正面（已经晚了）照样跳
        assertTrue(StepUp.jumpNow(g, 2.69, 0, 0.5, 1, 0, 0, true, 20));
    }

    @Test
    void noJumpWhenNotNeededOrNotSafe() {
        assertFalse(StepUp.jumpNow(new PathSearchTest.Grid(), 1.75, 0, 0.5, 1, 0, 0.1563, true, 20), "平地");
        assertFalse(StepUp.jumpNow(step(), 1.75, 0, 0.5, 1, 0, 0.1563, true, 1.0), "目的地在台阶跟前（离正面 0.25 格）");
        assertFalse(StepUp.jumpNow(step(), 1.75, 0, 0.5, -1, 0, 0.1563, true, 20), "背对台阶");
        assertFalse(StepUp.jumpNow(new PathSearchTest.Grid().box(3, 0, -3, 10, 1, 3, Cell.SOLID), 1.75, 0, 0.5, 1, 0, 0.1563, true, 20), "两格高的墙");
        assertFalse(StepUp.jumpNow(step().box(0, 2, -3, 10, 2, 3, Cell.SOLID), 1.75, 0, 0.5, 1, 0, 0.1563, true, 20), "头顶第二格有顶");
        assertFalse(StepUp.jumpNow(step().box(3, 2, -3, 10, 2, 3, Cell.SOLID), 1.75, 0, 0.5, 1, 0, 0.1563, true, 20), "台阶上面站不住（头挡）");
    }
}
