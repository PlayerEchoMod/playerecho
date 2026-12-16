package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class PhysicalMaceEntryTest {
    @Test void lostMaceFinishesTheRealAcceptedRecoveryButCannotStartAReadySpearMacroAfterward(){
        var f=new MaceSkillsTest();var air=new MaceAir(f.tiers);var hook=new MaceDive(f.h,Rng.seeded(1));var spear=new LungeChase(f.tiers);
        var slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key,air.entry(MaceAir.Lift.ELYTRA),"elytra"),new EngageSlot.Candidate(spear.id(),spear,"lunge")),air,hook,null);
        var mount=new SkillRun(slot,Purpose.ATTACK,Band.MAIN,0,0,Situation.ENGAGE);
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.wearingElytra=true;f.s.mace.chestHotbar=2;
        f.s.self.pos=new Vec3(0,20,0);f.s.self.eye=new Vec3(0,21.62,0);f.s.mace.groundY=0;
        var key=new DiveTransfer.Key(1,"body","world",new UUID(1,2),f.s.target().id,"order");var offer=new DiveTransfer(key,0);hook.offerNet(offer);
        f.out.clear();slot.tick(mount,f.ctx,f.out::add);var arb=new Arbiter();arb.resolve(0,f.out,List.of(offer.receiver()));offer.granted(arb.granted(),0);
        assertTrue(slot.adoptNet(offer,key,1));f.s.tick=2;f.out.clear();slot.tick(mount,f.ctx,f.out::add);
        arb.resolve(2,f.out,List.of(offer.receiver()));offer.granted(arb.granted(),2);assertTrue(offer.commit(key,3));
        slot.newEntries(false);f.s.mace.mace=-1;f.s.tick=4;f.out.clear();slot.tick(mount,f.ctx,f.out::add);
        assertTrue(slot.busy());assertEquals("recover",air.phase(),"the item loss must not release an airborne accepted owner");
        f.s.self.onGround=true;f.s.self.gliding=false;f.s.mace.wearingElytra=false;
        f.s.self.pos=new Vec3(0,1,0);f.s.self.eye=new Vec3(0,2.62,0);f.s.self.vel=Vec3.ZERO;
        f.s.mace.spear=4;f.s.mace.lunge=3;f.h.override("tier.spearStab",3);f.h.override("engage.air",1);f.h.override("lunge.use",1);f.h.override("mace.pursueWeight",0);
        var target=f.s.target();target.pos=new Vec3(0,1,4);target.eye=new Vec3(0,2.62,4);target.estVel=new Vec3(0,0,.2);target.dist=4;target.inReach=false;
        assertTrue(spear.ready(f.ctx));assertTrue(spear.suitability(f.ctx)>0,"calibrate the exact spear-only counterexample");
        f.s.tick=5;slot.tick(mount,f.ctx,f.out::add);assertFalse(slot.busy(),"actual ground contact finishes the old recovery in this frame");
        assertFalse(slot.busy(), "the disarmed macro releases its owner after landing");
        for(int tick=6;tick<20;tick++){f.s.tick=tick;f.out.clear();slot.tick(mount,f.ctx,f.out::add);assertFalse(slot.busy());}
        assertEquals(0,slot.picks().getOrDefault(spear.id(),0));
        // Calibrate that this is an entry gate, not an unavailable spear or an inert fake candidate.
        slot.newEntries(true);
        for(int tick=20;tick<100&&!slot.busy();tick++){f.s.tick=tick;slot.tick(mount,f.ctx,f.out::add);}
        assertTrue(slot.picks().getOrDefault(spear.id(),0)>0,"without the physical-item entry gate this same real spear candidate starts");
    }
    @Test void aLaterFollowMountCannotReplaceTheFinishedOwnerWithoutPhysicalMace(){
        var f=new FollowRouteTest();f.f.s.mace.mace=-1;
        assertFalse(f.lift.active());
        if(EngageSlot.entryAllowed(false,f.lift.active()))f.tick();
        assertFalse(f.lift.active(),"the old owner's finish cannot open the later FollowLift entry in this frame");
        assertEquals(0,f.f.s.tick,"no new macro or clock started");
        if(EngageSlot.entryAllowed(true,f.lift.active()))f.tick();
        assertTrue(f.lift.active(),"the real available wing/firework FollowLift would otherwise start without a mace");
    }
    @Test void ordinaryFlightDoesNotMeetTheMaceItemRequirement(){
        var route=new FollowRouteTest();route.f.s.mace.mace=-1;
        // Ordinary-column lift mount retains its original entry permission.
        route.tick();assertTrue(route.lift.active());
        route.f.s.self.onGround=false;route.f.s.self.gliding=true;
        for(int frame=0;frame<4;frame++){
            assertFalse(io.github.noncontextual.playerecho.brain.SkillClaims.Item.MACE.has.test(route.f.s));
            route.tick();
        }
    }

}
