package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.unit.StealthArrival;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StealthArrivalTest {
    private boolean tick(UnitFixtures.ArrivalClock clock, int now, double x, double targetX, boolean grounded, double speed) {
        return UnitFixtures.tick(clock, now, x, 1, 0, targetX, 1, 0, grounded, speed, 40);
    }

    @Test void teleportAndStandingFarAwayNeverStartTimer() {
        var clock = new UnitFixtures.ArrivalClock();
        assertEquals(16, StealthArrival.FRONT_DISTANCE);
        for (int now = 0; now < 2401; now++) assertFalse(tick(clock, now, 16, 0, true, 0));
    }

    @Test void arrivalNeedsFullUninterruptedDelayAfterActualSettling() {
        var clock = new UnitFixtures.ArrivalClock();
        for (int now = 0; now <= 40; now++) assertFalse(tick(clock, now, 2, 0, true, 0));
        assertTrue(tick(clock, 41, 2, 0, true, 0));
    }

    @Test void displacementOrTargetLeavingRangeRestartsEntireDelay() {
        var clock = new UnitFixtures.ArrivalClock();
        for (int now = 0; now <= 30; now++) assertFalse(tick(clock, now, 2, 0, true, 0));
        assertFalse(tick(clock, 31, 2.2, 0, true, 0));
        for (int now = 32; now < 72; now++) assertFalse(tick(clock, now, 2.2, 0, true, 0));
        assertTrue(tick(clock, 72, 2.2, 0, true, 0));
        assertFalse(tick(clock, 73, 2.2, 12, true, 0));
        assertFalse(tick(clock, 74, 2.2, 0, true, 0));
    }

    @Test void airborneMotionAndMissingTicksCannotCountAsStationaryTime() {
        var clock = new UnitFixtures.ArrivalClock();
        for (int now = 0; now < 60; now++) assertFalse(tick(clock, now, 2, 0, false, 0));
        for (int now = 60; now < 120; now++) assertFalse(tick(clock, now, 2, 0, true, .01));
        assertFalse(tick(clock, 200, 2, 0, true, 0));
        assertThrows(IllegalArgumentException.class, () -> UnitFixtures.tick(clock, 201, 2, 1, 0, 0, 1, 0, true, 0, 0));
    }
}
