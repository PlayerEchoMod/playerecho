package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BuildCadenceTest {
    @Test
    void restAlternatesOnlyOnLandingAndNeverStopsAnAirbornePlacement() {
        BuildCadence c = new BuildCadence(4);
        assertFalse(c.pause(true, 0));
        assertFalse(c.pause(false, 1));
        assertTrue(c.pause(true, 2));
        for (int t = 3; t < 6; t++) assertTrue(c.pause(true, t));
        assertFalse(c.pause(true, 6));
        assertFalse(c.pause(false, 7));
        assertFalse(c.pause(true, 8));
        assertFalse(c.pause(false, 9));
        assertTrue(c.pause(true, 10));
        assertFalse(c.pause(false, 11));
    }

    @Test
    void perfectTierDoesNotRestAndLongInactiveGapDoesNotInventALanding() {
        BuildCadence perfect = new BuildCadence(0);
        for (int t = 0; t < 50; t++) assertFalse(perfect.pause(t % 3 == 0, t));
        BuildCadence slow = new BuildCadence(8);
        slow.pause(false, 1);
        assertFalse(slow.pause(true, 100));
    }
}
