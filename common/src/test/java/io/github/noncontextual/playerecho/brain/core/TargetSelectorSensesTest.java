package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TargetSelectorSensesTest {
    @Test
    void calloutOriginSurvivesRetentionUntilAnotherAcquisition() {
        var policy = new SimpleTargetPolicy(80);
        assertEquals(7, SimpleTargetPolicyTest.selectNearest(policy,0, () -> -1, id -> false,
                () -> new SimpleTargetPolicy.Choice(7, SimpleTargetPolicy.Source.CALLOUT)));
        assertEquals(7, SimpleTargetPolicyTest.selectNearest(policy,1, () -> -1, id -> id == 7, () -> fail("retained target")));
        assertEquals(SimpleTargetPolicy.Source.CALLOUT, policy.lastAcquiredSource());
        assertEquals(3, SimpleTargetPolicyTest.selectNearest(policy,2, () -> -1, id -> false,
                () -> new SimpleTargetPolicy.Choice(3, SimpleTargetPolicy.Source.NEAREST)));
        assertEquals(SimpleTargetPolicy.Source.NEAREST, policy.lastAcquiredSource());
    }
}
