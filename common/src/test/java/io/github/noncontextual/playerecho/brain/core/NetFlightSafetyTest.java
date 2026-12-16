package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class NetFlightSafetyTest {
    @Test void existingBoostIsPredictedAndHitsTheWallBeforeAnotherRocketIsAuthorized() {
        var plain = NetFlightSafety.forecast(Vec3.ZERO, Vec3.ZERO, -90, 0, 0,
                p -> p.x() > 2 ? NetFlightSafety.Cell.BLOCK : NetFlightSafety.Cell.CLEAR);
        var boosted = NetFlightSafety.forecast(Vec3.ZERO, Vec3.ZERO, -90, 0, 6,
                p -> p.x() > 2 ? NetFlightSafety.Cell.BLOCK : NetFlightSafety.Cell.CLEAR);
        assertTrue(plain.clear()); assertFalse(boosted.clear());
        assertTrue(boosted.distance() < 3);
    }
    @Test void ceilingCollisionUsesVerticalBodyPositionAndOppositePitchCanEscape() {
        var up = NetFlightSafety.forecast(Vec3.ZERO, new Vec3(1,.1,0), -90, -35, 6,
                p -> p.y() > .5 ? NetFlightSafety.Cell.BLOCK : NetFlightSafety.Cell.CLEAR);
        var down = NetFlightSafety.forecast(Vec3.ZERO, new Vec3(1,.1,0), -90, 35, 6,
                p -> p.y() > .5 ? NetFlightSafety.Cell.BLOCK : NetFlightSafety.Cell.CLEAR);
        assertFalse(up.clear()); assertTrue(down.clear());
    }
    @Test void blockedOrUnloadedFirstSampleStopsImmediately() {
        AtomicInteger calls = new AtomicInteger();
        var result = NetFlightSafety.forecast(Vec3.ZERO, new Vec3(1,0,0), -90, 8, 6,
                p -> { calls.incrementAndGet(); return NetFlightSafety.Cell.BLOCK; });
        assertFalse(result.clear()); assertEquals(1,calls.get()); assertEquals(1,result.samples());
    }
    @Test void safeSupportContactStopsWithoutPredictingThroughTheGround() {
        AtomicInteger calls = new AtomicInteger();
        var result = NetFlightSafety.forecast(Vec3.ZERO, new Vec3(0,-1,0), 0, 35, 0,
                p -> { calls.incrementAndGet(); return NetFlightSafety.Cell.LAND; });
        assertTrue(result.clear()); assertEquals(1,calls.get());
    }
    @Test void normalFlightHasExactlySixNativeIntegrationSteps() {
        var result = NetFlightSafety.forecast(Vec3.ZERO, Vec3.ZERO, 0, 8, 0,
                p -> NetFlightSafety.Cell.CLEAR);
        assertTrue(result.clear()); assertEquals(6,result.samples());
    }
    @Test void evenExtremeVelocityKeepsTheDistanceAndSampleHardBounds() {
        for (double speed : new double[]{0,.1,1,10,1000}) {
            AtomicInteger calls = new AtomicInteger();
            var result = NetFlightSafety.forecast(Vec3.ZERO, new Vec3(speed,-speed/2,0), -90, 8, 6,
                    p -> { calls.incrementAndGet(); return NetFlightSafety.Cell.CLEAR; });
            assertTrue(result.distance() <= 24.000001);
            if (speed == 1000) {
                assertEquals(NetFlightSafety.End.UNKNOWN_BUDGET, result.end());
                assertFalse(result.clear(), "a checked prefix must not authorize another boost beyond the budget");
            }
            assertTrue(calls.get() <= NetFlightSafety.MAX_SAMPLES); assertEquals(calls.get(),result.samples());
        }
    }
    @Test void invalidMotionCannotAuthorizeBoostAndDoesNotQueryTheWorld() {
        var result = NetFlightSafety.forecast(Vec3.ZERO, new Vec3(Double.NaN,0,0), 0, 0, 6,
                p -> { fail("nonfinite motion must not reach world geometry"); return NetFlightSafety.Cell.CLEAR; });
        assertFalse(result.clear()); assertEquals(0,result.samples());
    }
    @Test void normalOwnRocketDoesNotMoveThePlayerBeforeItsFirstGlideStep() {
        var seen=new java.util.ArrayList<Vec3>();
        NetFlightSafety.forecast(Vec3.ZERO,Vec3.ZERO,0,0,6,p->{seen.add(p);return seen.size()==3?NetFlightSafety.Cell.LAND:NetFlightSafety.Cell.CLEAR;});
        // Vanilla bytecode order: glide(v), move(glide(v)), then the later born own rocket applies v += .1*look+.5*(1.5*look-v).
        // At yaw/pitch zero from rest: gravity -.02, upward correction +.002, alignment/damping -> y=-.01764,z=.001782.
        // These literals are independently expanded vanilla operations, not values computed by the forecast/Ballistics helpers.
        assertEquals(3,seen.size());
        assertEquals(new Vec3(0,-.01764,.001782).x(),seen.get(0).x(),1e-12);
        assertEquals(-.01764,seen.get(0).y(),1e-12);assertEquals(.001782,seen.get(0).z(),1e-12);
        // Only the second movement sees the previous rocket impulse: next velocity y=-.02541924,z=.844949952.
        assertEquals(-.04305924,seen.get(2).y(),1e-12);assertEquals(.846731952,seen.get(2).z(),1e-12);
    }
}
