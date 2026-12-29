package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TargetSelectorC7Test {
    @Test
    void assistedTargetRetainsTheNormalDropMargin() {
        var params = new TargetSelector.Params(32, 36, 60, 200, 20, 48, 4.5, null);
        assertEquals(52, params.assistDrop());
    }
}
