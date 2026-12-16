package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** R4-2：直走卡住看身体水平位移；目标半径内不计数。stuckTicks / step 取 skills/pursue.json L 档的值 */
class DirectStuckTest {
    private static final int TICKS = 20;
    private static final double STEP = 0.05, RADIUS = 2;

    /** 追同速移动的站位：离目的地一直 3 格（不降），身体每 tick 走 0.2 格——不算卡住 */
    @Test
    void followingAMovingStandIsNotStuck() {
        DirectStuck w = new DirectStuck();
        for (int i = 0; i < 5 * TICKS; i++) assertFalse(w.tick(0.2 * i, 0, 3, RADIUS, TICKS, STEP), "tick " + i);
    }

    /** 已在目标半径内站着不动：不计数 */
    @Test
    void standingInsideTheGoalRadiusIsNotStuck() {
        DirectStuck w = new DirectStuck();
        for (int i = 0; i < 5 * TICKS; i++) {
            assertFalse(w.tick(0, 0, 1.0, RADIUS, TICKS, STEP), "tick " + i);
            assertEquals(0, w.count());
        }
    }

    @Test
    void theObservedNearWallRimApproachNeedsAnExactGoalToReachTheStep() {
        // END16 UUID fc9f: pit feet20, existing rim feet21; horizontal centre remains .8 blocks away.
        double x = 41.69999998807907, z = 42.50009774370119;
        double d = Math.hypot(42.5 - x, 42.5 - z);
        assertTrue(d > 0 && d < RADIUS);
        DirectStuck loose = new DirectStuck(), exact = new DirectStuck();
        boolean handedToPath = false;
        for (int i = 0; i <= TICKS; i++) {
            assertFalse(loose.tick(x, z, d, RADIUS, TICKS, STEP), "the ordinary loose goal considers this close enough");
            handedToPath |= exact.tick(x, z, d, 0, TICKS, STEP);
        }
        assertTrue(handedToPath, "the precise rim must reach the original stuck window and request a walking path");
    }

    /** 真被挡：离目的地 5 格、身体不动——连着 stuckTicks tick 没动就算卡住 */
    @Test
    void blockedOutsideTheRadiusIsStuck() {
        DirectStuck w = new DirectStuck();
        assertFalse(w.tick(0, 0, 5, RADIUS, TICKS, STEP), "first tick sets the anchor");
        for (int i = 1; i < TICKS; i++) assertFalse(w.tick(0.001 * i, 0, 5, RADIUS, TICKS, STEP), "tick " + i);
        assertTrue(w.tick(0.001 * TICKS, 0, 5, RADIUS, TICKS, STEP));
        assertEquals(0, w.count(), "the count restarts after reporting");
    }

    /** 蹭着走（平均每 tick 不到 step）也算卡住；够 step 的不算 */
    @Test
    void creepingSlowerThanTheStepIsStuck() {
        DirectStuck slow = new DirectStuck(), ok = new DirectStuck();
        boolean slowStuck = false, okStuck = false;
        for (int i = 0; i <= TICKS; i++) {
            slowStuck |= slow.tick(0.04 * i, 0, 5, RADIUS, TICKS, STEP);
            okStuck |= ok.tick(0.06 * i, 0, 5, RADIUS, TICKS, STEP);
        }
        assertTrue(slowStuck);
        assertFalse(okStuck);
    }

    /** 被挡着计到一半走进了目标半径：计数清零 */
    @Test
    void enteringTheRadiusClearsTheCount() {
        DirectStuck w = new DirectStuck();
        for (int i = 0; i < TICKS / 2; i++) w.tick(0, 0, 5, RADIUS, TICKS, STEP);
        assertTrue(w.count() > 0);
        assertFalse(w.tick(0, 0, 2, RADIUS, TICKS, STEP));
        assertEquals(0, w.count());
        for (int i = 1; i < TICKS; i++) assertFalse(w.tick(0, 0, 5, RADIUS, TICKS, STEP), "tick " + i);
    }
}
