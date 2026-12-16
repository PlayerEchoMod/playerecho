package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NetEvadeGateTest {
    private static long next(long since,long now,double distance){return NetEvadeGate.next(since,now,distance,24,32,60);}
    @Test void oneBurstKeepsOriginalBoundaryAndCannotRearmEveryOtherTickNearTheSameThreat() {
        long since=next(-1,100,20);assertEquals(100,since);
        assertEquals(100,next(since,160,20));since=next(since,161,20);assertEquals(-2,since);
        for(long now=162;now<600;now++){since=next(since,now,20);assertEquals(-2,since,"timeout must not be a new evade grant");}
    }
    @Test void onlyActualClearanceRearmsAfterTheBurst() {
        assertEquals(-2,next(-2,200,24));assertEquals(-2,next(-2,201,32));
        long ready=next(-2,202,32.01);assertEquals(-1,ready);
        assertEquals(-1,next(ready,203,24));assertEquals(204,next(ready,204,23.99));
    }
    @Test void leavingBeforeTheDeadlineAllowsAnotherLegitimateThreatEncounter() {
        assertEquals(-1,next(100,110,33));assertEquals(111,next(-1,111,10));
    }
    @Test void noClockExtensionOccursWhileOrbitingOrMovingWithoutActualClearance() {
        long since=next(-1,20,18);
        for(long tick=21;tick<=80;tick++)assertEquals(20,next(since,tick,24+7*Math.sin(tick)));
        assertEquals(-2,next(since,81,18));
    }
    @Test void expiredBurstDoesNotRequireLandingOrForbidAnAerialReceiver() {
        long since=next(100,161,20);
        assertTrue(since<0,"existing chain eligibility can proceed; no onGround, target or support predicate is manufactured");
    }
}
