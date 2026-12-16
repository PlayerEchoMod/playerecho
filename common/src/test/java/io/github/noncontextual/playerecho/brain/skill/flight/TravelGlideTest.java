package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.control.AimModel;
import io.github.noncontextual.playerecho.brain.core.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TravelGlideTest {
    @Test void residualBoostCannotStartDescentBeforeCrossingIntoTheLastCheckedLegOrBelowTheGoal() {
        var goal = new Vec3(70, 12, 0);
        var route = java.util.List.of(new Vec3(20,18,0),new Vec3(54,18,0),goal);
        assertFalse(TravelGlide.finalLeg(route,new Vec3(12,20,0),goal,.6), "cruise before the approach remains powered if needed");
        assertFalse(TravelGlide.finalLeg(route,new Vec3(60,8,0),goal,.6), "a goal above us is not a descent plane yet");
        assertTrue(TravelGlide.finalLeg(route,new Vec3(55,18,0),goal,.6));
    }
    Snapshot flying() {
        var s = new Snapshot();
        s.self.pos = new Vec3(0, 8, 0); s.self.vel = new Vec3(1.5, .5, 0);
        s.self.yaw = -90; s.self.pitch = -20; s.self.gliding = true;
        s.mace.fireworkFlight = 1;
        return s;
    }

    @Test void durationUsesActualProfileAndDecisionCadenceWithoutDrawingMotorNoise() {
        var rng = Rng.seeded(71);
        var motor = new AimModel(new AimModel.Params(1, 1.7, 10, .06, .06, .02, 1, 1, 3, .15, .6, 10, 1.6, .15), rng);
        long draws = Rng.DRAWS[0];
        int actual = motor.turnTicks(45);
        assertEquals(actual, TravelGlide.turn(motor::turnTicks, 1, 45));
        assertEquals(actual * 4, TravelGlide.turn(motor::turnTicks, 4, 45));
        var s = flying(); s.lift.flightTurnTicks = motor::turnTicks;
        var guide = new TravelGlide(); guide.observe(new Object(), s);
        guide.steer(s, new Vec3(30, 0, 0));
        assertEquals(draws, Rng.DRAWS[0], "prediction must not step or re-plan the actual motor");
    }

    @Test void boostPresenceIsNotInterpretedAsOneTickRemaining() {
        var s = flying(); var route = new Object(); var guide = new TravelGlide();
        s.self.fireworkBoostLeft = 1; s.tick = 100; guide.observe(route, s);
        assertEquals(31, guide.remaining(s));
        s.tick = 104; guide.observe(route, s); assertEquals(27, guide.remaining(s));
        s.self.fireworkBoostLeft = 0; s.tick = 108; guide.observe(route, s); assertEquals(0, guide.remaining(s));
        s.self.fireworkBoostLeft = 1; s.tick = 112; guide.observe(route, s); assertEquals(31, guide.remaining(s));
    }

    @Test void observedLodDelaysApproachBeforeAnOtherwiseIdenticalTurn() {
        var a = flying(); var b = flying();
        a.lift.flightTurnTicks = b.lift.flightTurnTicks = degrees -> 5;
        var fast = new TravelGlide(); var slow = new TravelGlide(); var route = new Object();
        fast.observe(route, a); slow.observe(route, b);
        a.tick = 1; b.tick = 4; fast.observe(route, a); slow.observe(route, b);
        assertTrue(slow.approachDistance(b) > fast.approachDistance(a));
    }

    @Test void everyPredictionHasAFixedWorkBoundAndUnknownLongBoostDoesNotRequestPullUp() {
        var s = flying(); s.self.pos = new Vec3(0, 10000, 0);
        s.self.fireworkBoostLeft = 1; s.mace.fireworkFlight = 255;
        var guide = new TravelGlide(); guide.observe(new Object(), s);
        var choice = guide.steer(s, new Vec3(30, 0, 0));
        assertFalse(choice.complete()); assertTrue(choice.pitch() >= 0);
        assertTrue(choice.steps() <= TravelGlide.MAX_STEPS);
    }

    @Test void turnedPredictionUsesTheRequestedYawDirection() {
        var s = flying(); s.self.vel = Vec3.ZERO; s.self.yaw = 0; s.self.pitch = 15;
        s.lift.flightTurnTicks = angle -> 1;
        var guide = new TravelGlide(); var route = new Object(); guide.observe(route, s);
        s.tick = 1; guide.observe(route, s);
        var right = guide.trace(s, new Vec3(20, 0, 0), -90, 15, 12);
        var left = guide.trace(s, new Vec3(20, 0, 0), 90, 15, 12);
        assertTrue(right.complete() && left.complete());
        assertTrue(right.miss() < left.miss(), "forecast must turn toward +x rather than reverse the yaw error");
    }
}
