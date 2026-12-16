package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Real reflex -> real EngageSlot -> real Arbiter in the registered order; no manufactured macro phase. */
class FollowReturnReflexTest {
    final MaceSkillsTest f=new MaceSkillsTest();
    final MaceAir air=new MaceAir(f.tiers).flightClear((a,b)->true);
    final MaceDive hook=new MaceDive(f.h,Rng.seeded(3));
    final EngageSlot slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key,air.entry(MaceAir.Lift.ELYTRA),"elytra")),air,hook,f.h);
    final SkillRun mounted=new SkillRun(slot,null,Band.MAIN,1,0,Situation.IDLE);
    FollowReturnReflexTest(){
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.wearingElytra=true;f.s.mace.chestHotbar=5;
        f.s.self.pos=new Vec3(0,20,0);f.s.self.eye=new Vec3(0,21.62,0);f.s.self.vel=Vec3.ZERO;
        f.s.mace.groundY=f.s.mace.targetGroundY=0;f.s.situation=Situation.IDLE;
        f.s.target().inReach=f.s.target().crosshair=false;f.s.target().pos=new Vec3(0,0,40);f.s.target().eye=new Vec3(0,1.62,40);f.s.target().dist=44;
        f.h.override("tier.glide",1);f.h.override("dive.boost.use",0);f.h.override("diveRedive.use",0);f.h.override("elytra.steepScale",0);
        hook.offer();slot.tick(mounted,f.ctx,f.out::add);
        assertTrue(slot.busy()&&slot.airRunning());assertTrue(air.phase().endsWith(".dive"),"real legacy-yield entry must genuinely start the ordinary dive phase");
    }
    AirSmash reflex(){return new AirSmash(q->q.mace.mace,()->false,q->Double.NaN,()->slot.returnRecovery(f.s)).glideSwap(slot::glideSwap);}
    void contact(){
        f.s.targets.clear();var other=new Snapshot.EnemyView();other.id=2;other.visible=true;
        other.pos=new Vec3(0,0,2);other.eye=new Vec3(0,1.62,2);f.s.mace.others.add(other);
        f.s.self.pos=new Vec3(0,7,0);f.s.self.eye=new Vec3(0,8.62,0);f.s.self.vel=new Vec3(0,-1,0);f.s.self.pitch=0;f.s.tick=1;
        assertNotNull(MaceKit.contact(f.s,2,6,2.9));
    }
    @Test void ordinaryDiveReallyPredictsChestUseWithoutReturnCommitment(){
        contact();var reflex=reflex();var owner=new SkillRun(reflex,null,Band.STRIKE,0,0,Situation.IDLE);f.out.clear();
        assertFalse(slot.returnRecovery(f.s));
        reflex.tick(owner,f.ctx,f.out::add);
        assertTrue(f.out.stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_R)==Button.CLICK),"unprotected control must actually issue the old anticipatory chest USE");
    }
    @Test void firstReturnFrameReflexCannotStripWingOrStealRecoveryLookBeforeSlotTicks(){
        contact();f.s.combatDefendOnly=true;var reflex=reflex();var owner=new SkillRun(reflex,null,Band.STRIKE,0,0,Situation.IDLE);f.out.clear();
        long draws=Rng.DRAWS[0];String before=slot.state();
        assertTrue(slot.returnRecovery(f.s));assertEquals(before,slot.state());assertEquals(draws,Rng.DRAWS[0],"preview must not cancel, tick, or draw");
        // AirSmash is registered before EngageSlot; cancellation in slot.tick alone is too late.
        reflex.tick(owner,f.ctx,f.out::add);slot.tick(mounted,f.ctx,f.out::add);
        assertTrue(slot.busy()&&slot.state().contains("taskRecover"));
        var arb=new Arbiter();arb.resolve(f.s.tick,f.out,List.of(owner,mounted),false);
        assertFalse(arb.granted().stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_R)==Button.CLICK));
        assertFalse(arb.granted().stream().anyMatch(i->i.owner()==owner&&i.has(Channel.LOOK)));
        assertTrue(arb.granted().stream().anyMatch(i->i.owner()!=owner&&i.has(Channel.LOOK)));
        assertTrue(arb.granted().stream().anyMatch(i->i.owner()!=owner&&i.has(Channel.MOVE_PLANAR)));
        f.out.clear();f.s.tick++;f.s.combatDefendOnly=false;
        assertTrue(slot.returnRecovery(f.s),"the preview must protect the continuing ordinary recovery too");
        reflex.tick(owner,f.ctx,f.out::add);slot.tick(mounted,f.ctx,f.out::add);
        arb.resolve(f.s.tick,f.out,List.of(owner,mounted),false);
        assertFalse(arb.granted().stream().anyMatch(i->i.owner()==owner&&i.has(Channel.LOOK)));
        assertFalse(arb.granted().stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    @Test void samePreviewStillPermitsAnActuallyReachableFallingMaceHit(){
        f.s.tick=1;f.s.combatDefendOnly=true;f.s.targets.clear();
        var e=new Snapshot.EnemyView();e.id=2;e.visible=e.crosshair=e.inReach=true;e.pos=new Vec3(0,0,2);e.eye=new Vec3(0,1.62,2);f.s.targets.add(e);
        f.s.self.gliding=false;f.s.mace.wearingElytra=false;f.s.self.pos=new Vec3(0,1,0);f.s.self.eye=new Vec3(0,2.62,0);f.s.self.vel=new Vec3(0,-1,0);f.s.self.fallDistance=5;
        var reflex=reflex();
        var owner=new SkillRun(reflex,null,Band.STRIKE,0,0,Situation.IDLE);f.out.clear();reflex.tick(owner,f.ctx,f.out::add);slot.tick(mounted,f.ctx,f.out::add);
        var arb=new Arbiter();arb.resolve(f.s.tick,f.out,List.of(owner,mounted),false);
        assertTrue(arb.granted().stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_L)==Button.CLICK),"protection must preserve an actual in-reach survival smash");
    }

    @Test void netReservationIsNeverMisidentifiedAsAnOrdinaryReturnRecovery(){
        var net=new DiveTransferTest.Rig();net.adopt();
        assertTrue(net.slot.preparingNet());net.f.s.combatDefendOnly=true;
        assertFalse(net.slot.returnRecovery(net.f.s));
        assertEquals(AirSmash.GLIDE_NO,net.slot.glideSwap(net.f.s));
    }
}
