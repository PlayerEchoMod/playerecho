package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NetPilotCutRetryTest {
    @Test void aMissedCutReentersClimbWithoutRenewingTheEpisodeBudget() {
        NetPilot p = new NetPilot();
        p.track(0, new Vec3(0, 0, 1), 0);
        p.track(1, new Vec3(1, 0, 0), -90);
        double turned = p.turned();
        int attempts = p.goArounds();
        p.missedLanding(150);
        assertEquals(NetPilot.Phase.CLIMB, p.phase());
        assertEquals(turned, p.turned());
        assertEquals(attempts, p.goArounds());
        NetPilot.Sky sky = new NetPilot.Sky() {
            public double cover(Vec3 at) { return Double.POSITIVE_INFINITY; }
            public double exit(Vec3 at, double prefer) { return prefer; }
        };
        p.tick(NetPilot.GLOBAL + 1, new Vec3(10, 0, 0), new Vec3(1, -.2, 0), -90, new Vec3(0, 10, 0), 0, sky);
        assertTrue(p.fallback(), "the original global clock still expires");
        p.expire(400);
        p.missedLanding(401);
        assertTrue(p.spent(401), "an exhausted final approach cannot be rearmed");
    }
}
