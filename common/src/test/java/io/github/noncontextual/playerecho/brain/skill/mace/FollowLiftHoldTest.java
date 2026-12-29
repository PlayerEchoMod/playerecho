package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.SkillClaims.Fact;
import io.github.noncontextual.playerecho.brain.skill.Skill.Resource;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

/** W3 I6：phase → 占用 / 可打断 / 战斗可认领的表 */
class FollowLiftHoldTest {
    @Test
    void everyPhaseHasOneRow() {
        for (FollowLift.Phase p : FollowLift.Phase.values()) {
            assertNotNull(FollowLift.Hold.of(p, false), p.name());
            assertEquals(FollowLift.Hold.of(p, false), FollowLift.Hold.of(p, true) == FollowLift.Hold.PEARL_FLIGHT ? FollowLift.Hold.CROSSING : FollowLift.Hold.of(p, true));
        }
    }

    @Test
    void pearlInFlightHoldsNothing() {
        var h = FollowLift.Hold.of(FollowLift.Phase.CROSSING, true);
        assertEquals(FollowLift.Hold.PEARL_FLIGHT, h);
        assertFalse(h.body);
        assertFalse(h.claimable);
        assertEquals(Interruptibility.ANY, h.interrupt);
        assertTrue(FollowLift.Hold.of(FollowLift.Phase.CROSSING, false).body, "aiming / wind stage still holds the body");
    }

    @Test
    void onlyGlideAndDescentAreClaimableByCombat() {
        var claimable = EnumSet.noneOf(FollowLift.Phase.class);
        for (FollowLift.Phase p : FollowLift.Phase.values()) {
            var h = FollowLift.Hold.of(p, false);
            if (h.claimable) claimable.add(p);
            assertEquals(h.body, h.interrupt != Interruptibility.ANY, p.name());
        }
        assertEquals(EnumSet.of(FollowLift.Phase.ROUTE, FollowLift.Phase.BRAKE, FollowLift.Phase.DESCEND), claimable);
        assertFalse(FollowLift.Hold.of(FollowLift.Phase.IDLE, false).body);
    }

    @Test
    void idleLiftHoldsNoBody() {
        var lift = new FollowLift(null, FollowLift.Listener.NONE);
        assertFalse(lift.holdsBody());
        assertEquals(Interruptibility.ANY, lift.interruptibility(null));
    }

    @Test
    void cruiseReleasesOnlyHandsUntilAnotherRocketIsPending() {
        var lift = new FollowLift(null, FollowLift.Listener.NONE);
        var s = new io.github.noncontextual.playerecho.brain.core.Snapshot();
        s.self.gliding = true;
        s.lift.routeClear = true;
        s.self.fireworkBoostLeft = 20;
        lift.resumeRoute(s, java.util.List.of(s.self.pos), 0, lift.fireworkRequest);
        var gates = new io.github.noncontextual.playerecho.brain.SkillGates(f -> f == Fact.LIFT || f == Fact.LIFT_ACTIVE, () -> s)
                .skills(java.util.Map.of("lift", lift));
        assertNull(gates.holder(Resource.HANDS));
        assertFalse(gates.anyHolds(Resource.HANDS));
        assertTrue(gates.open("postureKeep"));
        for (Resource r : EnumSet.of(Resource.LEGS, Resource.LOOK, Resource.CARRIER)) assertEquals("lift", gates.holder(r));
        assertFalse(gates.open("sustain"));
        lift.hop = true;
        assertFalse(gates.open("postureKeep"), "a short hop keeps the hands for its rocket");
        lift.hop = false;
        lift.fireworkRequest.submit(1, 2, 1, false);
        assertEquals("lift", gates.holder(Resource.HANDS));
        assertFalse(gates.open("postureKeep"));
    }
}
