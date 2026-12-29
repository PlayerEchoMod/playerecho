package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaceEvadeTest {
    @Test void theFirstContactCanBeGuardedWhileTheSameFallCanStillPassBehind() {
        var s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.onGround = true;
        s.self.eye = new Vec3(0, DiveForecast.EYE, 0);
        s.mace.groundY = 0;
        var attacker = new DiveForecast.Body(.8, 5.9, 1.55, 0, -.9, -.5);
        var f = DiveForecast.forecast(attacker, false, 0, 0, 6, DiveForecast.defender(s), false, 0, true);
        var still = new MotionPath(s, f.horizon()).finish();
        var face = new ShieldFront.Cover(0, 1, 0);
        var first = f.first();
        assertTrue(face.blocks(first.x() - first.mx(), first.z() - first.mz(), f.etaMin()));
        assertEquals(1, MaceEvade.blocked(f, still, face, 0));
    }

    /** 珍珠落得越近飞得越短；路径在落地那一 tick 才换位置 */
    @Test
    void nearerPearlsLandSooner() {
        Snapshot s = new Snapshot();
        s.self.onGround = true;
        s.self.eye = new Vec3(0, DiveForecast.EYE, 0);
        double dy = Ballistics.PEARL_EYE_DROP - s.self.eye.y();
        double last = 0;
        for (double far : new double[]{4, 7, 10, 14, 19, 25}) {
            double[] aim = PearlPlan.aimAt(s, new Vec3(far, 0, 0));
            assertNotNull(aim);
            double t = Ballistics.pearlTicks(aim[1], dy, 0, 0);
            System.out.printf("COUNTER1218 pearl %.0f blocks: pitch %.1f, %.1f ticks%n", far, aim[1], t);
            assertTrue(t > last);
            assertEquals(far, Ballistics.pearlCross(aim[1], dy, 0, 0)[0], 0.05);
            last = t;
        }
        var at = MaceEvade.path(MaceEvade.Way.PEARL, s, 1, 0, 7, 5, 2);
        assertEquals(0, at.x(7) - s.self.pos.x(), 1e-6);
        assertEquals(7, at.x(8) - s.self.pos.x(), 1e-6);
    }
}
