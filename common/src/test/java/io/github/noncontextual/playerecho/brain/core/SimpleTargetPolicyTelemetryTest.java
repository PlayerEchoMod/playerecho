package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SimpleTargetPolicyTelemetryTest {
    @Test void retentionDoesNotPretendToReacquireAndInvalidationDoesNotFabricateASwitchReason() {
        var policy=new SimpleTargetPolicy(80);
        assertEquals(Long.MIN_VALUE,policy.lastAcquiredTick());
        policy.select(12,()->-1,i->false,()->9,()->-1);
        assertEquals(SimpleTargetPolicy.Source.LEADER,policy.lastAcquiredSource());
        assertEquals(12,policy.lastAcquiredTick());
        policy.select(13,()->-1,i->true,()->-1,()->-1);
        assertEquals(SimpleTargetPolicy.Source.RETAINED,policy.source());
        assertEquals(SimpleTargetPolicy.Source.LEADER,policy.lastAcquiredSource());
        assertEquals(12,policy.lastAcquiredTick());
        policy.select(14,()->-1,i->false,()->-1,()->-1);
        assertEquals(-1,policy.current());assertEquals(SimpleTargetPolicy.Source.NONE,policy.source());
        assertEquals(12,policy.lastAcquiredTick());
        policy.select(15,()->7,i->false,()->-1,()->-1);
        assertEquals(SimpleTargetPolicy.Source.EXPLICIT,policy.source());assertEquals(15,policy.lastAcquiredTick());
        policy.relocated();assertEquals(Long.MIN_VALUE,policy.lastAcquiredTick());
        assertEquals(SimpleTargetPolicy.Source.NONE,policy.lastAcquiredSource());
    }
}
