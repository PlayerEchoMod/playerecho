package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaceWindTest {
    @Test
    void lateralPushCanPreventContactWithoutResettingFall() {
        var me = new DiveForecast.Path() {
            public int length() { return DiveForecast.HORIZON + 1; }
            public double x(int k) { return 0; }
            public double y(int k) { return Math.max(0, 40 - k); }
            public double z(int k) { return 0; }
            public double height(int k) { return DiveForecast.HEIGHT; }
        };
        var start = new DiveForecast.Body(2, 36, 0, 0, -1, 0);
        var incoming = new DiveForecast.Incoming(start, 5, 0);
        var same = new MaceWind.Shot(0, Vec3.ZERO, 1, start, 0);
        var away = new MaceWind.Shot(0, Vec3.ZERO, 1, start.withVel(1.2, -1, 0), 0);
        assertTrue(same.again(me, incoming, false, 0, 0).chance() > .9);
        assertTrue(away.again(me, incoming, false, 0, 0).chance() < .1);
    }

    // CONTACT1228
    private static MaceWind.Shot shot(double speed, boolean gliding) {
        var him = new DiveForecast.Body[DiveForecast.HORIZON + 1];
        for (int k = 0; k < him.length; k++) him[k] = new DiveForecast.Body(0, 20 - speed * k, 0, 0, -speed, 0);
        return shot(him, gliding);
    }

    private static MaceWind.Shot shot(DiveForecast.Body[] him, boolean gliding) {
        MaceWind.Shot best = null;
        for (int go = 0; go < 10; go++) {
            MaceWind.Shot s = MaceWind.at(go, him, new Vec3(0, 1.62, 0), Vec3.ZERO, gliding ? 0.3 : 0.9, 0, 40);
            if (s != null && DiveForecast.fallAfterImpulse(9, s.pushed().vy(), gliding) <= 1 && (best == null || s.odds() > best.odds())) best = s;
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
        var fall = MaceWind.path(DiveForecast.observed(0, 20, 0, 0, -0.2, 0, false), false, 0, 90);
        assertNotNull(shot(fall, false));
        var dive = MaceWind.path(DiveForecast.observed(0, 20, 0, 0, -1.4, 0, true), true, 0, 90);
        assertTrue(dive[1].vy() < dive[0].vy());
        assertNull(shot(dive, true));
    }
}
