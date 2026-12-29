package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** THRUST1228 */
class PearlFlightTimingTest {
    private static final double EPS = .0007;

    private static Snapshot attached() {
        var s = new Snapshot();
        s.self.gliding = true;
        s.self.pos = new Vec3(5.48570, 12.00248, 0);
        s.self.eye = s.self.pos.add(new Vec3(0, .4, 0));
        s.self.projectileMotion = s.self.vel = new Vec3(.98570, .00248, 0);
        s.self.yaw = -90;
        s.self.pitch = -10;
        s.self.fireworkBoostLeft = 1;
        return s;
    }

    @Test void windInheritsMovementWhileThePlayerKeepsEndVelocity() {
        var s = attached();
        var path = new PearlWindAim.WindRelease(s, -90, -10);
        assertEquals(s.self.projectileMotion, path.inherited);
        path.until(1);
        assertEquals(6.45732, path.eye.x(), EPS);
        assertEquals(12.40464, path.eye.y(), EPS);
        assertEquals(.97162, path.inherited.x(), EPS);
        assertEquals(.00216, path.inherited.y(), EPS);
        var meet = new Thrown.Intercept(-90, -10, 2, Vec3.ZERO);
        var arrival = path.arrivalMotion(meet, 2, false);
        assertEquals(1.30148, arrival.x(), EPS);
        assertEquals(.15311, arrival.y(), EPS);
        path.until(2);
        assertEquals(7.75880, path.eye.x(), EPS);
        assertEquals(12.55775, path.eye.y(), EPS);
        assertEquals(arrival, path.inherited);
    }

    @Test void aNewHeadingCannotRotateTheImpulseFromThePreviousStep() {
        var s = attached();
        s.self.projectileMotion = new Vec3(.51, .11, -.8);
        var path = new PearlWindAim.WindRelease(s, -90, -10);
        assertEquals(.51, path.inherited.x());
        path.until(1);
        assertEquals(.97162, path.inherited.x(), EPS);
        var meet = new Thrown.Intercept(0, 0, 2, Vec3.ZERO);
        var after = path.arrivalMotion(meet, 2, false);
        double[] next = {1.32289, .14865, 0};
        Ballistics.glideStep(next, 0, 0);
        assertArrayEquals(next, new double[]{after.x(), after.y(), after.z()}, EPS);
        assertEquals(after, path.arrivalMotion(meet, 2, false));
        path.until(2);
        assertEquals(7.75880, path.eye.x(), EPS);
    }

    @Test void sharingTheWaitAcrossGapsLeavesTheBestInterceptUnchanged() {
        var s = new MaceSkillsTest().s;
        s.mace.pearl = 4;
        for (int mode = 0; mode < 3; mode++) {
            s.self.onGround = mode == 0;
            s.self.gliding = mode == 2;
            s.self.fireworkBoostLeft = mode == 2 ? 1 : 0;
            s.self.pos = new Vec3(0, mode == 0 ? 0 : 5, 0);
            s.self.eye = s.self.pos.add(new Vec3(0, mode == 2 ? .4 : 1.62, 0));
            s.self.projectileMotion = new Vec3(.17, -.04, .05);
            s.self.vel = new Vec3(.31, -.1, 0);
            double yaw = Ballistics.yawTo(s.self.pos, s.target().pos);
            PearlWindAim.Plan best = null;
            for (int pitch = -90; pitch <= -30; pitch += 5) {
                for (int gap = 1; gap <= 5; gap++) {
                    var p = PearlWindAim.weigh(s, s.target(), yaw, pitch, gap, 1);
                    if (p != null && (best == null || p.score() > best.score())) best = p;
                }
            }
            assertNotNull(best, "mode " + mode);
            assertEquals(best, PearlWindAim.best(s, s.target()), "mode " + mode);
        }
    }
}
