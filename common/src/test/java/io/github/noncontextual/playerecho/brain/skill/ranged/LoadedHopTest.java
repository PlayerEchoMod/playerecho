package io.github.noncontextual.playerecho.brain.skill.ranged;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LoadedHopTest {
    @Test void hopsOnlyWhileLoadedGroundedAndDry() {
        assertTrue(LoadedHop.hop(true, false, true, false, 0.3, 0.1));
        assertFalse(LoadedHop.hop(false, false, true, false, 0.3, 0.1), "not loaded");
        assertFalse(LoadedHop.hop(true, true, true, false, 0.3, 0.1), "charging is the other phase");
        assertFalse(LoadedHop.hop(true, false, false, false, 0.3, 0.1), "airborne");
        assertFalse(LoadedHop.hop(true, false, true, true, 0.3, 0.1), "in fluid");
        assertFalse(LoadedHop.hop(true, false, true, false, 0.3, 0.3));
        assertFalse(LoadedHop.hop(true, false, true, false, 0, 0), "rate 0 never hops");
    }

    @Test void chanceIsRateTimesTierScaleClamped() {
        assertEquals(0.15, LoadedHop.chance(0.3, 0.5), 1e-9);
        assertEquals(1, LoadedHop.chance(2, 1), 1e-9);
        assertEquals(0, LoadedHop.chance(-1, 1), 1e-9);
    }

    /** W2-5 ③: lateness is a cost on the chance, monotone, not a cut-off */
    @Test void lateShotCostLowersTheChanceSmoothly() {
        assertEquals(0, LoadedHop.late(12, 12));
        assertEquals(0, LoadedHop.late(12, CrossbowPlan.NEVER));
        assertEquals(12, LoadedHop.late(12, 0));
        assertEquals(0.25, LoadedHop.weighed(0.25, 0, 3), 1e-12);
        double prev = 0.25;
        for (int late = 1; late <= 12; late++) {
            double c = LoadedHop.weighed(0.25, late, 3);
            assertTrue(c > 0 && c < prev, "late " + late + ": " + c);
            prev = c;
        }
        assertTrue(LoadedHop.weighed(0.25, 4, 6) > LoadedHop.weighed(0.25, 4, 2), "a soldier who accepts more lateness hops more");
        assertEquals(0, LoadedHop.weighed(0.25, 1, 0), 1e-12);
    }

    /** W2-5 ④ */
    @Test void ticksToFireReadsTheShotWindow() {
        assertEquals(0, CrossbowPlan.ticksToFire(true, 10, 24, 0, 0, CrossbowPlan.Shield.CLEAR));
        assertEquals(7, CrossbowPlan.ticksToFire(true, 10, 24, 7, 3, CrossbowPlan.Shield.CLEAR));
        assertEquals(9, CrossbowPlan.ticksToFire(true, 10, 24, 2, 9, CrossbowPlan.Shield.CLEAR));
        assertEquals(CrossbowPlan.NEVER, CrossbowPlan.ticksToFire(false, 10, 24, 0, 0, CrossbowPlan.Shield.CLEAR));
        assertEquals(CrossbowPlan.NEVER, CrossbowPlan.ticksToFire(true, 30, 24, 0, 0, CrossbowPlan.Shield.CLEAR));
        assertEquals(CrossbowPlan.NEVER, CrossbowPlan.ticksToFire(true, 10, 24, 0, 0, CrossbowPlan.Shield.HOLD));
    }
}
