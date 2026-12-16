package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AnglesTest {
    @Test
    void offsetWrapRetainsTheOriginalDoubleRounding() {
        assertEquals(0L, Double.doubleToRawLongBits(Angles.wrapWithOffset(-0.0)));
        assertEquals(0L, Double.doubleToRawLongBits(Angles.wrapWithOffset(Math.ulp(1.0))));
        assertEquals(-180.0, Angles.wrapWithOffset(180.0));
        assertEquals(179.75, Angles.wrapWithOffset(-180.25));
        assertEquals(-0.25, Angles.wrapWithOffset(719.75));
    }
}
