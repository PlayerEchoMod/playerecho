package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaceWindTest {
    private static MaceWind.Shot shot(double speed, boolean gliding) {
        Snapshot.ThreatView v = new Snapshot.ThreatView();
        v.pos = new Vec3(0, 20, 0);
        v.vel = new Vec3(0, -speed, 0);
        v.gliding = gliding;
        DiveForecast.Body[] him = MaceWind.path(v, 0);
        MaceWind.Shot best = null;
        for (int go = 0; go < 10; go++) {
            MaceWind.Shot s = MaceWind.at(go, him, new Vec3(0, 1.62, 0), Vec3.ZERO, gliding ? 0.3 : 0.9, gliding, 0, 40);
            if (s != null && (best == null || s.odds() > best.odds())) best = s;
        }
        return best;
    }

    /** 滑翔的快一点也拦得住，自由落体的快了就拦不住 */
    @Test
    void windStopsGlidersFasterThanFallers() {
        assertNotNull(shot(0.2, false));
        assertNull(shot(1.4, false));
        assertTrue(shot(1.4, true).odds() > 0);
        assertNull(shot(1.9, true));
    }
}
