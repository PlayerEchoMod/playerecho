package io.github.noncontextual.playerecho.brain.core;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DiveCutContactTest {
    private static final Vec3 POS = new Vec3(10.993968380615115, 50.73986077738429, 13.973931202664971);
    private static final Vec3 VEL = new Vec3(-1.18477985872148, -0.3300281170203193, 0.2894456632492437);
    private static final Vec3 GOAL = new Vec3(7.5, 50, 15.5);
    private static final DiveCut.Support PLATFORM = new DiveCut.Support("end", List.of(new DiveCut.Top(3, 8, 13, 18, 50)));

    @Test void trialFourCrossesTheTopBeforeItsBodyReachesThePlatform() {
        // Independent native trace: after two moves the feet are still above 50 and x>8.3.
        // The third Y move crosses 50 before X moves toward the platform; Y cannot land there.
        var contact = DiveCut.contact(POS, VEL, 50, 0, 60);
        assertNotNull(contact);
        assertEquals(3, contact.tick());
        // Native float friction vs the predictor's double .91 differs by <1e-7 over these three moves.
        assertEquals(8.731038819998503, contact.beforeHorizontal().x(), 1e-7);
        assertEquals(14.526772426441312, contact.beforeHorizontal().z(), 1e-7);
        assertEquals(7.749922562440044, contact.land().x(), 1e-7);
        assertTrue(contact.beforeHorizontal().x() > 8.3, "before the Y collision the body is still beyond the platform's east edge");
        assertTrue(contact.land().x() < 8 && contact.land().x() > 3, "the post-X endpoint alone looks safe");
        assertTrue(contact.land().sub(GOAL).horizontalLength() < DiveCut.DIVE_XZ);
        assertTrue(DiveCut.cutWindow(POS, VEL, GOAL, 20, 3), "the original endpoint rule admits this exact trace");
        assertFalse(DiveCut.cut(POS, VEL, GOAL, 20, 3, PLATFORM));
    }

    @Test void enteringTheSameRealPlatformBeforeTheVerticalMoveAllowsTheCut() {
        assertTrue(DiveCut.cut(new Vec3(10.4, POS.y(), POS.z()), VEL, GOAL, 20, 3, PLATFORM));
    }

    @Test void unknownOtherWorldOtherHeightAndPartialShapesCannotInventSupport() {
        Vec3 pos = new Vec3(7.5, 51, 15.5), vel = new Vec3(0, -.4, 0);
        assertFalse(DiveCut.cut(pos, vel, GOAL, 20, 3));
        assertFalse(DiveCut.cut(pos, vel, GOAL, 20, 3, PLATFORM.in("nether")));
        assertFalse(DiveCut.cut(pos, vel, GOAL, 20, 3, new DiveCut.Support("end", List.of(new DiveCut.Top(3, 8, 13, 18, 49.5)))));
        var narrow = new DiveCut.Support("end", List.of(new DiveCut.Top(7, 7.1, 15, 16, 50)));
        assertFalse(DiveCut.cut(pos, vel, GOAL, 20, 3, narrow), "a shape elsewhere in the floor cell is not a full cube");
    }

    @Test void confirmedCutFailureHandsBackBelowTheRealTargetPlaneWithoutWaitingForTheVoid() {
        assertFalse(DiveCut.missed(false, new Vec3(8.3, 50.00800509786339, 14.5), GOAL));
        assertTrue(DiveCut.missed(false, new Vec3(8.3, 49.9, 14.5), GOAL));
        assertFalse(DiveCut.missed(true, new Vec3(7.9, 50, 14.5), GOAL));
    }
}
