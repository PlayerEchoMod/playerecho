package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BridgeFlowTest {
    @Test void followingAtEqualSpeedDoesNotRequireTwoBlockSpacing() {
        assertFalse(BridgeFlow.waitAhead(1.0, 0, 0, false, false));
        assertTrue(BridgeFlow.waitAhead(0.7, 0, 0, false, false));
        assertTrue(BridgeFlow.waitAhead(1.0, 0, 0.2, false, false));
        assertFalse(BridgeFlow.waitAhead(-0.5, 0, 0.2, false, false));
        assertFalse(BridgeFlow.waitAhead(0.5, 1, 0.2, false, false));
    }
    @Test void opposingTrafficKeepsPriorityAndLongerClearance() {
        assertTrue(BridgeFlow.waitAhead(2, 0, 0.2, true, false));
        assertFalse(BridgeFlow.waitAhead(2, 0, 0.2, true, true));
    }
    @Test void stillLeaderIsWaitedForOnlyUntilPatienceRunsOut() {
        assertTrue(BridgeFlow.worthWaiting(0, false, 0, 0.03, 20));
        assertTrue(BridgeFlow.worthWaiting(0, false, 19, 0.03, 20));
        assertFalse(BridgeFlow.worthWaiting(0, false, 20, 0.03, 20));
        assertFalse(BridgeFlow.worthWaiting(0.03, false, 600, 0.03, 20), "at the still threshold is still");
    }
    @Test void movingOrQueuedLeaderIsAlwaysWorthWaitingFor() {
        assertTrue(BridgeFlow.worthWaiting(0.1, false, 600, 0.03, 20));
        assertTrue(BridgeFlow.worthWaiting(0, true, 600, 0.03, 20));
        assertFalse(BridgeFlow.still(0.1, false, 0.03));
        assertFalse(BridgeFlow.still(0, true, 0.03), "a leader queueing behind its own leader is not blocking");
        assertTrue(BridgeFlow.still(0.01, false, 0.03));
    }
}
