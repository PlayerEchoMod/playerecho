package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TargetSelectorTest {
    @Test
    void worldChangeClearsOnlySharedTargetFailures() {
        var failures = new AtomFailMemory();
        failures.record(AtomFailMemory.Kind.TARGET, 7, 0, 0, 100);
        failures.record(AtomFailMemory.Kind.NAV, 7, 0, 0, 100);
        assertTrue(failures.blocked(AtomFailMemory.Kind.TARGET, 7, 1));
        TargetSelector.relocated(failures);
        assertFalse(failures.blocked(AtomFailMemory.Kind.TARGET, 7, 1));
        assertTrue(failures.blocked(AtomFailMemory.Kind.NAV, 7, 1));
    }
}
