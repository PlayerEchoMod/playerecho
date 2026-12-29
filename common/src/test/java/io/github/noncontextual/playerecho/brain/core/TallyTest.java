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

    /** 推演说三成、实际也三成：不再打折。说九成、实际三成：压下来。说一成、实际三成：抬上去 */
    @Test
    void aForecastThatIsRightIsLeftAlone() {
        Tally t = new Tally();
        for (int i = 0; i < 30; i++) {
            t.add("right", i % 10 < 3, 0.3, 0);
            t.add("boastful", i % 10 < 3, 0.9, 0);
            t.add("shy", i % 10 < 3, 0.1, 0);
        }
        assertEquals(1, t.rate("right", 0), 1e-6);
        assertEquals(0.3, 0.9 * t.rate("boastful", 0), 0.1);
        assertTrue(t.rate("shy", 0) > 1.5);
    }
}
