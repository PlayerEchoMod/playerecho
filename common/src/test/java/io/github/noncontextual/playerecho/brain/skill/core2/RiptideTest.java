package io.github.noncontextual.playerecho.brain.skill.core2;

import io.github.noncontextual.playerecho.brain.core.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiptideTest {
    @Test void levelAndPitchAddToExistingMotion() {
        for (double speed : new double[]{1.5, 2.25, 3}) {
            var use = Snapshot.Use.trident(false, speed, true, 0, null);
            assertEquals(1 + speed / 2, Spin.push(new Vec3(0, 1, 0),
                    Ballistics.direction(0, -30), use.spin()).y(), 1e-6);
        }
    }

    @Test void onlyGroundAddsLift() {
        assertEquals(1.2, Spin.start(Vec3.ZERO, true).y());
        assertEquals(Vec3.ZERO, Spin.start(Vec3.ZERO, false));
    }

    @Test void spinSweepsTheWholeBoxAndContactReversesMotion() {
        assertEquals(20, Spin.TICKS);
        var v = new Vec3(3, 0, 0);
        assertEquals(0, Spin.miss(Vec3.ZERO, v, new Vec3(2, 0, 0), 1.8));
        assertTrue(Spin.miss(Vec3.ZERO, v, new Vec3(2, .6, 0), 1.8) > Spin.WIDTH);
        assertEquals(-.6, Spin.rebound(v).x(), 1e-6);
    }

    @Test void manualOrTouchUsesSpinBaseWithoutSmash() {
        assertEquals(8, Spin.raw(1, 0, false));
        assertEquals(12, Spin.raw(1, 0, true));
        assertEquals(3.2, Spin.raw(.5, 0, true));
    }

    @Test void waterAndAscentClearFallButRainAloneDoesNot() {
        assertEquals(0, Spin.fall(2, -1, true));
        assertEquals(0, Spin.fall(2, 1, false));
        assertEquals(3, Spin.fall(2, -1, false));
    }

    @Test void wetAtBothEndsAndDurable() {
        assertEquals(10, Ballistics.TRIDENT_MIN_USE);
        assertFalse(Snapshot.Use.trident(false, 3, false, 0, null).accepts());
        assertFalse(Snapshot.Use.trident(true, 3, true, 0, null).accepts());
        assertTrue(Snapshot.Use.trident(false, 3, true, 0, null).accepts());
    }
}
