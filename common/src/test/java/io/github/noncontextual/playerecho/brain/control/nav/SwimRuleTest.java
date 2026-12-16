package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-SWIM-AIR-1（TODO 4zal）：整个人在水下、没按跳 / 潜行时替兵按跳上浮换气 */
class SwimRuleTest {
    @Test void onlyVisibleTargetsDuringSurfaceWalkingCanBorrowGaze() {
        assertTrue(SwimRule.canTrackOnFoot(true, false, false, false, false, false));
        assertFalse(SwimRule.canTrackOnFoot(false, false, false, false, false, false), "lost sight");
        assertFalse(SwimRule.canTrackOnFoot(true, true, false, false, false, false), "eyes underwater");
        assertFalse(SwimRule.canTrackOnFoot(true, false, true, false, false, false), "swim pose");
        assertFalse(SwimRule.canTrackOnFoot(true, false, false, true, false, false), "active swim input");
        assertFalse(SwimRule.canTrackOnFoot(true, false, false, false, true, false), "surface for air");
        assertFalse(SwimRule.canTrackOnFoot(true, false, false, false, false, true), "escape");
    }

    @Test void submergedWithoutKeysSwimsUp() {
        assertTrue(SwimRule.surfaceForAir(true, false, false, false, false), "on the riverbed with no keys: swim up");
        assertFalse(SwimRule.surfaceForAir(false, false, false, false, false), "eyes above the surface: no forced jump");
        assertFalse(SwimRule.surfaceForAir(true, true, false, false, false), "already jumping");
        assertFalse(SwimRule.surfaceForAir(true, false, true, false, false), "sneaking = diving on purpose");
        assertFalse(SwimRule.surfaceForAir(true, false, false, true, false), "gliding");
        assertFalse(SwimRule.surfaceForAir(true, false, false, false, true), "in a boat");
    }
}
