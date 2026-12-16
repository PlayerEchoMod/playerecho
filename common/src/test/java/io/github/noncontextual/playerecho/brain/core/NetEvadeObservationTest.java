package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NetEvadeObservationTest {
    private static long at(long since,long now,double knownDistance,boolean fresh){return NetEvadeGate.observed(since,now,knownDistance,24,32,60,fresh);}
    @Test void unseenLocationsCannotArmOrRearmABurst() {
        assertEquals(-1,at(-1,100,12,false));
        assertEquals(100,at(-1,100,12,true));
        assertEquals(-2,at(-2,200,12,false));
    }
    @Test void losingVisibilityKeepsTheOriginalBoundedBurstAndCannotBlockAReceiverForever() {
        long since=at(-1,100,12,true);
        assertEquals(100,at(since,160,12,false));
        since=at(since,161,12,false);assertEquals(-2,since);
        for(long now=162;now<500;now++)assertEquals(-2,at(since,now,12,false));
    }
    @Test void MovingAwayFromTheLastKnownPointDoesNotGrantANewEncounterWithNoObservation() {
        long ready=at(100,110,33,false);assertEquals(-1,ready);
        assertEquals(-1,at(ready,111,12,false));
        assertEquals(112,at(ready,112,12,true));
    }
    @Test void freshObservationsRetainTheOriginalNearClearAndTimeoutBoundaries() {
        assertEquals(-1,at(-1,100,24,true));assertEquals(100,at(-1,100,23.99,true));
        assertEquals(-2,at(-2,200,32,true));assertEquals(-1,at(-2,200,32.01,true));
        assertEquals(100,at(100,160,12,true));assertEquals(-2,at(100,161,12,true));
    }
    @Test void missingCoordinatesAndBackwardsTimeNeverLeaveAnActiveStaleGate() {
        assertEquals(-2,at(100,101,Double.NaN,false));assertEquals(-2,at(100,99,12,false));
        assertEquals(-1,at(-1,101,Double.NaN,false));
    }
}
