package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TallyTest {
    @Test
    void missesLowerTheRateHitsRaiseItAndOldOnesFade() {
        Tally t = new Tally();
        assertEquals(1, t.rate("a", 0));
        t.add("a", false, 0);
        double one = t.rate("a", 0);
        t.add("a", false, 0);
        double two = t.rate("a", 0);
        assertTrue(two < one && one < 1);
        assertEquals(1, t.rate("b", 0));
        assertTrue(t.rate("a", 800) > two);
        t.add("a", true, 0);
        assertTrue(t.rate("a", 0) > two);
    }
}
