package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaceEvadeTest {
    /** 珍珠落得越近飞得越短；路径在落地那一 tick 才换位置 */
    @Test
    void nearerPearlsLandSooner() {
        Snapshot s = new Snapshot();
        s.self.onGround = true;
        double last = 0;
        for (double far : new double[]{4, 7, 10, 14, 19, 25}) {
            double t = Ballistics.pearlTicks(MaceEvade.pearlPitch(s, 1, 0, far), MaceEvade.FEET, 0, 0);
            System.out.printf("COUNTER1218 pearl %.0f blocks: pitch %.1f, %.1f ticks%n", far, MaceEvade.pearlPitch(s, 1, 0, far), t);
            assertTrue(t > last);
            assertEquals(far, Ballistics.pearlCross(MaceEvade.pearlPitch(s, 1, 0, far), MaceEvade.FEET, 0, 0)[0], 0.05);
            last = t;
        }
        double[][] at = MaceEvade.path(MaceEvade.Way.PEARL, s, 1, 0, 7, 5, 2);
        assertEquals(0, at[7][0] - s.self.pos.x(), 1e-6);
        assertEquals(7, at[8][0] - s.self.pos.x(), 1e-6);
    }
}
