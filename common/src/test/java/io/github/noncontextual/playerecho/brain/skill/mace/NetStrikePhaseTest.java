package io.github.noncontextual.playerecho.brain.skill.mace;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NetStrikePhaseTest {
    @Test void realGlideEntryDefersOnlyDuringDescentWithATargetAndNeverAfterRecoveryOrCancel() {
        var f = new MaceSkillsTest();
        f.falling(); f.s.self.gliding = true; f.s.mace.wearingElytra = true;
        assertFalse(f.air.striking(f.s));
        f.air.beginFromGlide(f.owner(), f.ctx);
        assertTrue(f.air.striking(f.s));
        f.s.target().visible = false;
        assertTrue(f.air.striking(f.s), "geometry memory, not per-frame visibility, controls short occlusion");
        f.s.targets.clear(); assertFalse(f.air.striking(f.s));
        var g = new MaceSkillsTest(); g.falling(); g.air.beginFromGlide(g.owner(), g.ctx);
        g.air.cancel(); assertFalse(g.air.striking(g.s));
        g.air.beginRecovery(g.ctx); assertFalse(g.air.striking(g.s));
    }
    @Test void delegatedCombatKeepsItsOwnPermissionWithoutAnEngageSlot() {
        var f = new FlightContinuationTest(); f.f.s.self.pitch=65; f.f.s.self.yaw=0; f.combatPreconditions();
        var continuation=f.setup(q->new FlightContinuation.Plan(java.util.List.of(),null));
        continuation.tick(f.run,f.f.ctx,x->{});
        f.f.s.self.vel=new io.github.noncontextual.playerecho.brain.core.Vec3(0,-1,0);
        assertTrue(continuation.combatPermitted(f.f.s)); assertTrue(f.air.striking(f.f.s));
        f.f.s.lift.taskKey=new Object(); assertFalse(continuation.combatPermitted(f.f.s));
        f.f.s.tick=301; assertFalse(continuation.combatPermitted(f.f.s));
    }
    @Test void realGroundLiftAndRisingBodyAreNotCommittedStrikes() {
        var f = new MaceSkillsTest();
        f.air.begin(f.air.entry(MaceAir.Lift.WIND_HEIGHT), MaceAir.Lift.WIND_HEIGHT, f.ctx);
        assertFalse(f.air.striking(f.s));
        f.falling(); assertFalse(f.air.striking(f.s));
        f.air.beginFromGlide(f.owner(), f.ctx);
        f.s.self.vel = new io.github.noncontextual.playerecho.brain.core.Vec3(0, .1, 0);
        assertFalse(f.air.striking(f.s));
    }
}
