package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.flight.FlightActions;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** THRUST1228 */
class BoostTimingTest {
    private static final double EPS = .0007;
    private static final double[] X = {4.5, 5.48570, 6.45732, 7.75880, 9.22253, 10.76608, 12.34889, 13.95102, 15.56264, 17.17894};
    private static final double[] Y = {12, 12.00248, 12.00464, 12.15775, 12.38842, 12.65885, 12.94964, 13.25084, 13.55733, 13.86654};

    private static Snapshot start() {
        var s = new Snapshot();
        s.self.pos = new Vec3(X[0], Y[0], 0);
        s.self.vel = new Vec3(1, 0, 0);
        s.self.gliding = true;
        s.self.yaw = -90;
        s.self.pitch = -10;
        s.mace.firework = 3;
        s.mace.fireworkFlight = 1;
        return s;
    }

    @Test void oneClickMatchesNativePlayerPositionsAndEndVelocity() {
        var s = start();
        var fire = FlightActions.estimate(s, null, true, false);
        assertTrue(fire.rocket());
        assertEquals(1, fire.delay());
        var path = new MotionPath(s, 9).until(fire.delay()).boost(Ballistics.direction(-90, -10)).finish();
        for (int tick = 0; tick < X.length; tick++) {
            assertEquals(X[tick], path.x(tick), EPS, "x " + tick);
            assertEquals(Y[tick], path.y(tick), EPS, "y " + tick);
        }
        var v = new double[3];
        var avg = Exposure.glide(s, -90, -10, 1, 0, fire.delay(), v);
        assertEquals(X[8], X[0] + avg.x() * 8, EPS);
        assertEquals(Y[8], Y[0] + avg.y() * 8, EPS);
        assertArrayEquals(new double[]{1.64289, .30081, 0}, v, EPS);
    }

    @Test void attachmentAfterOneTickPushesAtTheEndOfTheNextMove() {
        var s = start();
        s.self.pos = new Vec3(X[1], Y[1], 0);
        s.self.vel = new Vec3(.98570, .00248, 0);
        s.self.fireworkBoostLeft = 1;
        var path = new MotionPath(s, 2).finish();
        assertEquals(X[2], path.x(1), EPS);
        assertEquals(Y[2], path.y(1), EPS);
        assertEquals(X[3], path.x(2), EPS);
        assertEquals(Y[3], path.y(2), EPS);
        assertFalse(FlightActions.estimate(s, null, true, false).rocket());
    }

    @Test void landingCancelsThePulseBeforeItCanMoveThePlayer() {
        var s = start();
        s.self.vel = new Vec3(1, -.19, 0);
        s.mace.groundY = 11.9;
        var free = new MotionPath(s, 4).finish();
        s.self.fireworkBoostLeft = 2;
        var loaded = new MotionPath(s, 4).until(1).boost(Ballistics.direction(-90, -10)).finish();
        for (int i = 1; i <= 4; i++) {
            assertEquals(11.9, loaded.y(i), 1e-6);
            assertEquals(free.x(i), loaded.x(i), 1e-6);
        }
    }

    @Test void lowObstacleOnTheSecondStepDistinguishesAttachedFromNew() {
        var s = start();
        NetFlightSafety.Probe obstacle = p -> p.x() > 6.3 && p.y() < 12.05
                ? NetFlightSafety.Cell.BLOCK : NetFlightSafety.Cell.CLEAR;
        assertFalse(NetFlightSafety.forecast(s.self.pos, s.self.vel, -90, -10, 6, Ballistics.THRUST_DELAY - 1, obstacle).clear());
        assertTrue(NetFlightSafety.forecast(s.self.pos, s.self.vel, -90, -10, 6, obstacle).clear());
    }

    @Test void heldUseMustReleaseBeforeClickWhileAlreadyGliding() {
        var s = start();
        s.self.usingItem = true;
        var fire = FlightActions.estimate(s, null, true, false);
        assertEquals(2, fire.delay());
        assertEquals(fire.delay(), FlightActions.propulsionTicks(s));
        assertEquals(0, fire.openAt());
    }
}
