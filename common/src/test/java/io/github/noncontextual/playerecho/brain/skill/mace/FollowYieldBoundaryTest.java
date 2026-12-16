package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Reproduces the actual Engage-before-FollowLift mount order, not an arbitrary host offer. */
class FollowYieldBoundaryTest {
    @Test void aRealFollowRouteYieldMustNotBecomeAnAcceptedAttackAfterTargetLossBeforeTheNextDecision(){
        var route=new FollowRouteTest();var f=route.f;var hook=new MaceDive(f.h,Rng.seeded(1));
        var air=new MaceAir(f.tiers);var slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key,air.entry(MaceAir.Lift.ELYTRA),"elytra")),air,hook,f.h);
        var mount=new SkillRun(slot,Purpose.ATTACK,Band.MAIN,0,0,Situation.ENGAGE);
        route.lift.dive(hook::dive);f.h.override("glideSmash.use",1);
        // Actual host ordering: Engage first; active FollowLift closes its gate.
        slot.tick(mount,f.ctx,f.out::add);route.tick();
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.self.pos=new Vec3(0,6,0);f.s.self.eye=new Vec3(0,7.62,0);
        f.s.mace.chestHotbar=2;f.s.mace.targetGroundY=0;
        assertTrue(route.lift.active());route.tick();
        var target=new Snapshot.EnemyView();target.id=10;target.visible=true;target.pos=new Vec3(14,0,0);target.eye=new Vec3(14,1.62,0);f.s.targets.add(target);
        assertTrue(route.lift.active(),"Engage is gated before the FollowLift yield in this frame");route.tick();
        assertFalse(route.lift.active(),"the real route released into its existing dive hook");
        f.s.targets.clear();f.out.clear();slot.tick(mount,f.ctx,f.out::add);
        assertEquals(0,slot.picks().getOrDefault("glideSmash",0),"a one-frame-old route handoff must recheck its target");
    }
}
