package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SelectorTest {
    @Test
    void failureCoolsDownThenTheOddsComeBack() {
        Selector sel = new Selector();
        assertEquals(1, sel.odds("crit", 100));
        sel.failed("crit", 100, 10);
        double last = 0;
        for (long t = 100; t < 110; t++) {
            assertTrue(sel.cooling("crit", t), "tick " + t);
            assertTrue(sel.odds("crit", t) >= last, "把握只升不降");
            last = sel.odds("crit", t);
        }
        assertFalse(sel.cooling("crit", 110));
        assertTrue(sel.odds("crit", 110) < 1, "过了冷却仍打折");
        assertFalse(sel.cooling("plain", 100), "别的招不受影响");
    }

    @Test
    void zeroHalfLifeOrANewPremiseDoesNotBlock() {
        Selector sel = new Selector();
        sel.failed("eat", 100, 0);
        assertFalse(sel.cooling("eat", 100));
        long[] premise = {1};
        sel.bind(new Selector.Retry(null, k -> premise[0], k -> AtomFailMemory.RETRY_COST));
        sel.failed("crit", 100, 10);
        assertTrue(sel.cooling("crit", 101));
        premise[0] = 2;
        assertFalse(sel.cooling("crit", 101), "前提变了：立即可重选");
    }
}
