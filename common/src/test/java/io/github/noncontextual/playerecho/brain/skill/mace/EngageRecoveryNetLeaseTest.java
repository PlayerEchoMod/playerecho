package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EngageRecoveryNetLeaseTest {
    static final class Rig {
        final MaceSkillsTest f=new MaceSkillsTest();
        final MaceDive hook=new MaceDive(f.h,f.ctx.rng);
        final EngageSlot slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key,f.air.entry(MaceAir.Lift.ELYTRA),"elytra")),f.air,hook,null);
        final SkillRun mount=new SkillRun(slot,Purpose.ATTACK,Band.MAIN,0,0,null);
        final Object lease=new Object();
        final IntentOwner source;
        Rig(){
            f.h.override("engage.air",1);f.s.mace.elytraHotbar=2;f.s.mace.chestHotbar=8;f.s.mace.groundY=0;
            slot.decide(f.ctx,mount);assertTrue(slot.busy(),"a real ordinary Engage macro starts through normal selection");
            f.s.tick=901;f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.wearingElytra=true;
            f.s.self.pos=new Vec3(0,20,0);f.s.self.eye=new Vec3(0,20.4,0);f.s.self.vel=new Vec3(0,-.2,.6);
            f.out.clear();slot.tick(mount,f.ctx,f.out::add);
            assertEquals("recover",f.air.phase(),"the original macro's real timeout enters Recovery without writing its phase");
            assertTrue(slot.recoveryForNet());source=f.out.stream().filter(i->i.has(Channel.LOOK)).findFirst().orElseThrow().owner();
            f.s.tick=902;f.out.clear();
        }
        void grant(DiveTransfer offer){
            var arbiter=new Arbiter();arbiter.resolve(f.s.tick,f.out,List.of(offer.receiver()));offer.granted(arbiter.granted(),f.s.tick);
        }
        void transfer(){assertTrue(slot.yieldRecoveryToNet(lease,f.s,true));assertFalse(slot.busy());assertTrue(slot.netRecoveryOwned());}
    }
    @Test void aNativeRescueRequestWithoutAcceptedBodyInputsKeepsTheExactOldRecoveryOwner(){
        var r=new Rig();long draws=Rng.DRAWS[0];
        assertFalse(r.slot.yieldRecoveryToNet(r.lease,r.f.s,false));assertFalse(r.slot.yieldRecoveryToNet(null,r.f.s,true));
        assertTrue(r.slot.busy());assertFalse(r.slot.netRecoveryOwned());
        r.slot.tick(r.mount,r.f.ctx,r.f.out::add);
        var arbiter=new Arbiter();arbiter.resolve(r.f.s.tick,r.f.out,List.of((SkillRun)r.source));
        assertTrue(arbiter.granted().stream().anyMatch(i->i.owner()==r.source&&i.has(Channel.LOOK)));
        assertTrue(arbiter.granted().stream().anyMatch(i->i.owner()==r.source&&i.has(Channel.MOVE_PLANAR)));
        assertFalse(r.slot.yieldRecoveryToNet(r.lease,r.f.s,false),"even actual old-source Arbiter grants are not a native Net HEAD receipt");
        assertTrue(r.slot.busy());assertEquals(draws,Rng.DRAWS[0]);
    }
    @Test void illegalBodyAndInventoryDoNotReleaseAnAlreadyRunningRecovery(){
        for(int bad=0;bad<9;bad++){
            var r=new Rig();switch(bad){
                case 0->r.f.s.self.gliding=false;case 1->r.f.s.mace.wearingElytra=false;case 2->r.f.s.mace.elytraUsable=false;
                case 3->r.f.s.self.usingItem=true;case 4->r.f.s.mace.inventoryBusy=true;case 5->r.f.s.inv.cursorEmpty=false;
                case 6->r.f.s.inv.slotLock=1;case 7->r.f.s.self.onGround=true;case 8->r.f.s.self.inWater=true;
            }
            assertFalse(r.slot.yieldRecoveryToNet(r.lease,r.f.s,true));assertTrue(r.slot.busy());assertFalse(r.slot.netRecoveryOwned());
        }
    }
    @Test void aConfirmedNativeOwnerSuspendsOnlyTheOldRunAndCannotRenewItsClock(){
        var r=new Rig();long draws=Rng.DRAWS[0];r.transfer();
        for(int tick=903;tick<920;tick++){r.f.s.tick=tick;r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);assertTrue(r.f.out.isEmpty());}
        r.slot.finishRecoveryNetLease(new Object(),true);assertTrue(r.slot.netRecoveryOwned());assertFalse(r.slot.busy());
        r.slot.finishRecoveryNetLease(r.lease,true);assertFalse(r.slot.netRecoveryOwned());assertTrue(r.slot.busy());
        r.f.s.tick=1_405;r.f.s.self.gliding=false;r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);
        assertTrue(r.f.out.stream().noneMatch(i->Boolean.TRUE.equals(i.get(Channel.JUMP))||i.get(Channel.MOUSE_R)==Button.CLICK),"source Recovery's original400 operation ticks have expired");
        assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.source));assertEquals(draws,Rng.DRAWS[0]);
        r.f.s.self.gliding=true;r.f.s.tick++;r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);
        assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.source&&i.has(Channel.LOOK)),"old owner resumes safe landing control, not its old attack");
    }
    @Test void leasedRecoveryAllowsOnlyTheExistingPreparedAdoptedPrimedReceiverProtocol(){
        var r=new Rig();r.transfer();
        var key=new DiveTransfer.Key(7,"life","world",new UUID(1,2),r.f.s.target().id,"order");var offer=new DiveTransfer(key,r.f.s.tick);r.hook.offerNet(offer);
        r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);assertNotNull(offer.receiver());assertFalse(offer.adopted());
        r.grant(offer);assertTrue(r.slot.adoptNet(offer,key,r.f.s.tick));
        r.f.s.tick++;r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);assertTrue(offer.initialized());
        assertTrue(r.f.out.stream().allMatch(i->i.owner()==offer.receiver()));assertTrue(r.slot.netRecoveryOwned(),"old provenance stays retained until the native receiver commit");
        r.grant(offer);assertTrue(offer.commit(key,r.f.s.tick));
        r.slot.finishRecoveryNetLease(r.lease,false);assertFalse(r.slot.netRecoveryOwned());
        r.f.s.tick++;r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);
        assertTrue(r.f.out.stream().noneMatch(i->i.owner()==r.source));
        r.slot.finishRecoveryNetLease(r.lease,true);assertFalse(r.slot.netRecoveryOwned(),"a retired source cannot be revived later");
    }
    @Test void cancelledReceiverReturnsTheExactOldRecoveryInsteadOfCreatingAnotherRun(){
        var r=new Rig();r.transfer();
        var key=new DiveTransfer.Key(7,"life","world",new UUID(1,2),r.f.s.target().id,"order");var offer=new DiveTransfer(key,r.f.s.tick);r.hook.offerNet(offer);
        r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);r.grant(offer);assertTrue(r.slot.adoptNet(offer,key,r.f.s.tick));
        r.slot.rejectNet(offer);r.slot.finishRecoveryNetLease(r.lease,true);r.f.out.clear();r.f.s.tick++;r.slot.tick(r.mount,r.f.ctx,r.f.out::add);
        assertTrue(r.slot.busy());assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.source&&i.has(Channel.LOOK)));
    }
    @Test void aHigherPriorityRealReflexDenyingTheReceiverPoseCannotCommitOrDropTheNativeLease(){
        var r=new Rig();r.transfer();
        var key=new DiveTransfer.Key(7,"life","world",new UUID(1,2),r.f.s.target().id,"order");var offer=new DiveTransfer(key,r.f.s.tick);r.hook.offerNet(offer);
        r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);
        var reflex=new SkillRun(r.f.air.entry(MaceAir.Lift.ELYTRA),Purpose.ESCAPE,Band.REFLEX,9,r.f.s.tick,null);
        r.f.out.add(Intent.of(reflex).put(Channel.LOOK,Aim.steady(new Vec3(2,20,2))));
        var arbiter=new Arbiter();arbiter.resolve(r.f.s.tick,r.f.out,List.of(offer.receiver(),reflex));offer.granted(arbiter.granted(),r.f.s.tick);
        assertTrue(arbiter.granted().stream().anyMatch(i->i.owner()==reflex));assertFalse(r.slot.adoptNet(offer,key,r.f.s.tick));
        assertFalse(offer.committed());assertTrue(r.slot.netRecoveryOwned());assertFalse(r.slot.busy());
        r.slot.rejectNet(offer);r.slot.finishRecoveryNetLease(r.lease,true);r.f.out.clear();r.f.s.tick++;
        r.slot.tick(r.mount,r.f.ctx,r.f.out::add);assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.source&&i.has(Channel.LOOK)));
    }
    @Test void continuationOwnedRecoveryIsExcludedFromThisOrdinarySourceProtocol(){
        var r=new Rig();var continuation=new FlightContinuation(r.f.air,new FollowLift(r.f.tiers,null),s->null);
        r.f.air.continuation(continuation);continuation.begin((SkillRun)r.source,r.f.ctx,FlightContinuation.Source.AIR,0,1_000,new FireworkRequest());
        assertFalse(r.slot.recoveryForNet());assertFalse(r.slot.yieldRecoveryToNet(r.lease,r.f.s,true));assertTrue(r.slot.busy());
    }
    @Test void anExplicitAbortRetiresSuspendedRecoveryBeforeAnyLaterNativeFailureCanResumeIt(){
        var r=new Rig();r.transfer();r.slot.abort();assertFalse(r.slot.netRecoveryOwned());
        r.slot.finishRecoveryNetLease(r.lease,true);assertFalse(r.slot.busy());assertFalse(r.slot.netRecoveryOwned());
        r.f.out.clear();r.f.s.tick++;r.slot.tick(r.mount,r.f.ctx,r.f.out::add);
        assertTrue(r.f.out.stream().noneMatch(i->i.owner()==r.source));
    }
    @Test void abortAlsoCancelsAnAdoptedUncommittedReceiverWithoutResurrectingItsOldSource(){
        var r=new Rig();r.transfer();
        var key=new DiveTransfer.Key(7,"life","world",new UUID(1,2),r.f.s.target().id,"order");var offer=new DiveTransfer(key,r.f.s.tick);r.hook.offerNet(offer);
        r.f.out.clear();r.slot.tick(r.mount,r.f.ctx,r.f.out::add);r.grant(offer);assertTrue(r.slot.adoptNet(offer,key,r.f.s.tick));
        r.slot.abort();assertTrue(offer.cancelled());assertFalse(r.slot.netRecoveryOwned());assertFalse(r.slot.busy());
        r.slot.finishRecoveryNetLease(r.lease,true);assertFalse(r.slot.busy());assertNull(r.hook.netOffer());
    }
    @Test void anOrdinaryMacroWhichHasNotEnteredRecoveryCannotBeReleasedByNativeRescue(){
        var f=new MaceSkillsTest();f.h.override("engage.air",1);f.s.mace.elytraHotbar=2;f.s.mace.chestHotbar=8;
        var slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key,f.air.entry(MaceAir.Lift.ELYTRA),"elytra")),f.air,new MaceDive(f.h,f.ctx.rng),null);
        var mount=new SkillRun(slot,Purpose.ATTACK,Band.MAIN,0,0,null);slot.decide(f.ctx,mount);assertTrue(slot.busy());
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.wearingElytra=true;
        assertFalse(slot.yieldRecoveryToNet(new Object(),f.s,true));assertTrue(slot.busy());
    }
}
