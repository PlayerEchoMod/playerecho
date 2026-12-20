package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** COUNTER1218：他边落边拐时，同样的跑开离他更近 */
class DiveClearanceTest {
    private static double[][] line(double perTick) {
        double[][] at = new double[DiveForecast.HORIZON + 1][];
        for (int k = 0; k < at.length; k++) at[k] = new double[]{perTick * k, 0, 0};
        return at;
    }

    @Test
    void steeringDiverClosesTheGap() {
        var diver = new DiveForecast.Body(0, 12, 0, 0, -0.8, 0);
        double stand = DiveForecast.clearance(diver, 5, 0, line(0), 0, 0);
        double straight = DiveForecast.clearance(diver, 5, 0, line(0.5), 0, 0), steer = DiveForecast.clearance(diver, 5, 0, line(0.5), 0, Ballistics.AIR_ACCEL_SPRINT);
        assertTrue(stand < 0, "standing still is in reach: " + stand);
        assertTrue(straight > stand && steer > stand);
        assertTrue(steer < straight, steer + " vs " + straight);
    }

    @Test
    void noContactWindowIsInfinite() {
        var diver = new DiveForecast.Body(0, 1, 0, 0, 0, 0);
        assertEquals(Double.POSITIVE_INFINITY, DiveForecast.clearance(diver, 0, 0, line(0), 0, 0));
    }
}
