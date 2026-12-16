package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real controller preparation and arbitration across both native confirmation points. */
class DiveTransferTest {
    private static final UUID DRAGON=new UUID(1,2);
    static final class CountingRng implements Rng {
        final Rng inner=Rng.seeded(52);int calls;
        public double nextDouble(){calls++;return inner.nextDouble();}public float nextFloat(){calls++;return inner.nextFloat();}
        public int nextInt(int n){calls++;return inner.nextInt(n);}public long nextLong(){calls++;return inner.nextLong();}
        public boolean nextBoolean(){calls++;return inner.nextBoolean();}public double nextGaussian(){calls++;return inner.nextGaussian();}
    }
    static final class Rig {
        final MaceSkillsTest f=new MaceSkillsTest();final CountingRng rng=new CountingRng();
        final SkillContext c=new SkillContext(f.s,null,null,f.h,Purpose.ATTACK,rng);
        final MaceAir air=new MaceAir(f.tiers);final MaceDive hook=new MaceDive(f.h,Rng.seeded(1));
        final EngageSlot slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key,air.entry(MaceAir.Lift.ELYTRA),"elytra")),air,hook,f.h);
        final SkillRun mount=new SkillRun(slot,Purpose.ATTACK,Band.MAIN,0,0,Situation.ENGAGE);
        final DiveTransfer.Key key=new DiveTransfer.Key(1,"body","end",DRAGON,1,"order-7");
        final DiveTransfer offer=new DiveTransfer(key,0);
        Rig(){
            f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.wearingElytra=true;
            f.s.self.pos=new Vec3(0,20,0);f.s.self.eye=new Vec3(0,21.62,0);f.s.self.vel=new Vec3(.4,-.4,0);
            f.s.mace.groundY=f.s.mace.targetGroundY=0;f.s.mace.chestHotbar=2;
            var t=f.s.target();t.pos=new Vec3(14,0,0);t.eye=new Vec3(14,1.62,0);t.dist=24;t.inReach=false;
            hook.offerNet(offer);
        }
        void tick(long now){f.s.tick=now;f.out.clear();slot.tick(mount,c,f.out::add);}
        List<Intent> grants(long now){var arb=new Arbiter();arb.resolve(now,f.out,List.of(offer.receiver()));return new ArrayList<>(arb.granted());}
        void write(long now){offer.granted(grants(now),now);}
        void adopt(){tick(0);write(0);assertTrue(slot.adoptNet(offer,key,1));}
        void noItemOperations(){assertTrue(f.out.stream().noneMatch(i->i.has(Channel.HOTBAR)||i.has(Channel.MOUSE_R)||i.has(Channel.MOUSE_L)));}
    }
    @Test void pendingPreparationDoesNotInitializeOrSpendTheCombatMacro(){
        var r=new Rig();
        for(int tick=0;tick<5;tick++){
            r.tick(tick);assertNotNull(r.offer.receiver());assertFalse(r.slot.busy());assertEquals(0,r.rng.calls);
            assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));r.noItemOperations();
            assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.offer.receiver()&&i.has(Channel.LOOK)));
            assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.offer.receiver()&&i.has(Channel.MOVE_PLANAR)&&i.has(Channel.JUMP)&&i.plan().flight()));
        }
    }
    @Test void realPreparationGrantNativeAdoptionBrainInitializationAndSecondGrantPrecedeMacroExecution(){
        var r=new Rig();r.tick(0);var owner=r.offer.receiver();r.write(0);
        assertFalse(r.offer.adopted());assertEquals(0,r.rng.calls);
        assertTrue(r.slot.adoptNet(r.offer,r.key,1));assertTrue(r.slot.busy());assertTrue(r.slot.ownsNet(r.offer));
        assertEquals(0,r.rng.calls,"HEAD only reserves the receiving owner");
        assertFalse(r.offer.commit(r.key,1),"preparation grant cannot certify an initialized controller");
        r.tick(2);assertTrue(r.offer.initialized());assertEquals(0,r.rng.calls,"priming the receiving pose does not start macro clocks or draw parameters");r.noItemOperations();
        assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));assertTrue(r.slot.preparingNet());
        assertFalse(r.offer.commit(r.key,2),"initialization must discard the old preparation grant");
        r.write(2);assertTrue(r.offer.commit(r.key,3));r.tick(4);
        assertFalse(r.slot.preparingNet());assertTrue(r.slot.busy());assertEquals(1,r.slot.picks().get("glideSmash"));assertTrue(r.rng.calls>0);
        assertNull(r.hook.netOffer());assertTrue(r.f.out.stream().anyMatch(i->i.owner()==owner));
    }
    @Test void secondGrantNearTheLeaseBoundaryStartsMacroClocksOnlyAfterCommit(){
        var r=new Rig();r.f.h.override("tier.glide",1);r.adopt();
        for(int now=2;now<19;now++){
            r.tick(now);assertEquals(0,r.rng.calls);r.noItemOperations();
            assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));
        }
        r.tick(19);r.write(19);assertTrue(r.offer.commit(r.key,20));
        r.tick(21);assertEquals(1,r.slot.picks().get("glideSmash"));assertTrue(r.rng.calls>0);
        assertFalse(r.slot.preparingNet());assertTrue(r.slot.busy());
        // At 203 the real DIVE age is 182 ticks. If initialized at priming tick 2,
        // the unchanged 200-tick DIVE timeout would already have forced recovery.
        r.f.s.tick=203;r.f.out.clear();
        assertEquals(Status.RUNNING,r.air.tick(r.offer.receiver(),r.c,r.f.out::add));
        assertEquals("aim.glide.dive",r.air.phase(),"the phase clock must begin on actual macro start at tick 21");
    }
    @Test void aContextLostAfterFinalCommitStillCreatesRecoveryInsteadOfLateOldAttack(){
        var r=new Rig();r.adopt();r.tick(2);r.write(2);assertTrue(r.offer.commit(r.key,3));
        r.f.s.targets.clear();r.tick(4);
        assertEquals("recover",r.air.phase());assertTrue(r.slot.busy());
        assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));
        assertTrue(r.f.out.stream().anyMatch(i->i.has(Channel.LOOK)));
    }
    @Test void aTaskRevokedAfterFinalCommitKeepsTheReceivedOwnerForRecovery(){
        var r=new Rig();r.adopt();r.tick(2);r.write(2);assertTrue(r.offer.commit(r.key,3));
        r.offer.cancel(); // The host rechecked life/world/current issued order before the next Brain frame.
        r.tick(4);assertTrue(r.slot.busy());assertEquals("recover",r.air.phase());
        assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));
        assertTrue(r.f.out.stream().anyMatch(i->i.has(Channel.LOOK)));
    }
    @Test void realArbiterLookOnlyOrMoveOnlyCannotAdoptAndCannotCommit(){
        for(boolean initialized:new boolean[]{false,true})for(boolean denyLook:new boolean[]{true,false}){
            var r=new Rig();if(initialized){r.adopt();r.tick(2);}else r.tick(0);
            IntentOwner blocker=new IntentOwner(){public Band band(){return Band.REFLEX;}public int regOrder(){return 0;}public void denied(Intent i){}};
            var intents=new ArrayList<>(r.f.out);
            intents.add(denyLook?Intent.of(blocker).put(Channel.LOOK,Aim.steady(Vec3.ZERO))
                    :Intent.of(blocker).put(Channel.MOVE_PLANAR,new Move(0,0)).put(Channel.JUMP,false));
            var arb=new Arbiter();long now=initialized?2:0;arb.resolve(now,intents,List.of(r.offer.receiver(),blocker));r.offer.granted(arb.granted(),now);
            assertFalse(initialized?r.offer.commit(r.key,now+1):r.slot.adoptNet(r.offer,r.key,now+1));
            assertFalse(r.offer.committed());
        }
    }
    @Test void staleGrantDifferentOwnerAndMissingDecisionCannotInventConfirmation(){
        var r=new Rig();r.tick(0);r.write(0);assertFalse(r.slot.adoptNet(r.offer,r.key,2));
        var unrelated=new SkillRun(new FollowLift(r.f.tiers,null),Purpose.APPROACH,Band.MAIN,0,0,Situation.IDLE);
        var fake=List.of(Intent.of(unrelated).put(Channel.LOOK,Aim.steady(Vec3.ZERO)),Intent.of(unrelated).put(Channel.MOVE_PLANAR,new Move(0,0)).put(Channel.JUMP,false).plan(MoveGuard.Plan.flight("other")));
        r.offer.granted(fake,2);assertFalse(r.slot.adoptNet(r.offer,r.key,3));
        r.offer.granted(List.of(),3);assertFalse(r.slot.adoptNet(r.offer,r.key,4));
    }
    @Test void rescueLifeWorldDragonAndOrderIdentityAreRecheckedAtBothNativeBoundaries(){
        var keys=List.of(new DiveTransfer.Key(2,"body","end",DRAGON,1,"order-7"),
                new DiveTransfer.Key(1,"new-body","end",DRAGON,1,"order-7"),
                new DiveTransfer.Key(1,"body","nether",DRAGON,1,"order-7"),
                new DiveTransfer.Key(1,"body","end",new UUID(3,4),2,"order-7"),
                new DiveTransfer.Key(1,"body","end",DRAGON,1,"order-8"));
        for(var key:keys){
            var r=new Rig();r.tick(0);r.write(0);assertFalse(r.slot.adoptNet(r.offer,key,1));assertFalse(r.slot.busy());
            r=new Rig();r.adopt();r.tick(2);r.write(2);assertFalse(r.offer.commit(key,3));
            r.slot.rejectNet(r.offer);assertFalse(r.slot.busy());assertTrue(r.offer.cancelled());
        }
    }
    @Test void aSingleNonRenewingLeaseBoundsPreparationAdoptionAndInitialization(){
        var r=new Rig();r.tick(0);r.write(0);r.tick(19);r.write(19);assertTrue(r.slot.adoptNet(r.offer,r.key,20));
        r.tick(21);assertFalse(r.slot.busy());assertTrue(r.offer.cancelled());assertFalse(r.offer.initialized());assertEquals(0,r.rng.calls);
        r=new Rig();r.adopt();r.tick(2);r.tick(19);r.write(19);
        assertFalse(r.offer.commit(r.key,21),"new grants do not renew the offer");r.slot.rejectNet(r.offer);assertFalse(r.slot.busy());
    }
    @Test void targetBodyEquipmentAndNativeTransactionChangesBeforeInitializationRejectToTheStillOwningNet(){
        for(int missing=0;missing<9;missing++){
            var r=new Rig();r.adopt();
            switch(missing){
                case 0->r.f.s.targets.clear();case 1->r.f.s.self.gliding=false;case 2->r.f.s.mace.elytraUsable=false;
                case 3->r.f.s.mace.mace=-1;case 4->r.f.s.mace.chestHotbar=-1;case 5->r.f.s.mace.inventoryBusy=true;
                case 6->r.f.s.inv.cursorEmpty=false;case 7->r.f.s.self.onGround=true;case 8->r.f.s.target().id=99;
            }
            r.tick(2);assertTrue(r.offer.cancelled());assertFalse(r.slot.busy());assertEquals(0,r.rng.calls);
            assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));
        }
    }
    @Test void hostRejectionAfterInitializationClearsOnlyTheUncommittedRunWithoutEmittingEquipmentActions(){
        var r=new Rig();r.adopt();r.tick(2);assertTrue(r.offer.initialized());r.noItemOperations();
        r.f.s.mace.inventoryBusy=true;r.f.s.inv.cursorEmpty=false;r.slot.rejectNet(r.offer);
        assertFalse(r.slot.busy());assertTrue(r.offer.cancelled());assertNull(r.hook.netOffer());
        assertTrue(r.f.s.mace.inventoryBusy);assertFalse(r.f.s.inv.cursorEmpty);assertFalse(r.offer.commit(r.key,3));
    }
    @Test void receiverBusyWithAnActualMacroDoesNotConsumeThePendingNetOffer(){
        var r=new Rig();r.hook.clearNet(r.offer);r.hook.offer();r.tick(0);assertTrue(r.slot.busy());
        r.hook.offerNet(r.offer);r.tick(1);assertNull(r.offer.receiver());assertFalse(r.offer.cancelled());
        assertEquals(1,r.slot.picks().get("glideSmash"));
    }
    @Test void actualAirSmashCallbackCannotUseTheOldRecoveryPhaseDuringNativeAdoption(){
        var r=new Rig();var target=r.f.s.target();
        var old=r.air.beginFromGlide(r.air.entry(MaceAir.Lift.ELYTRA),r.c);
        r.f.s.targets.clear();r.air.tick(old,r.c,r.f.out::add);assertEquals("recover",r.air.phase());
        r.f.s.targets.add(target);r.adopt();assertTrue(r.slot.busy());assertTrue(r.slot.preparingNet());
        assertEquals("recover",r.air.phase(),"HEAD adoption has not initialized the new macro");
        r.f.s.self.pos=new Vec3(0,4.5,0);r.f.s.self.eye=new Vec3(0,6.12,0);r.f.s.self.vel=new Vec3(0,-1.6,0);
        target.pos=Vec3.ZERO;target.eye=new Vec3(0,1.62,0);target.dist=4.5;r.f.s.self.fallDistance=5;
        assertNotNull(MaceKit.contact(r.f.s,AirSmash.SWAP_FROM,AirSmash.SWAP_TO,2.9));
        var control=new AirSmash(q->q.mace.mace,()->false).glideSwap(q->AirSmash.GLIDE_ANY);
        r.f.out.clear();control.tick(r.f.owner(),r.c,r.f.out::add);
        assertTrue(r.f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK),"old recover permission would cause a real armor-use intent");
        var actual=new AirSmash(q->q.mace.mace,()->false).glideSwap(r.slot::glideSwap);
        r.f.out.clear();actual.tick(r.f.owner(),r.c,r.f.out::add);
        assertTrue(r.f.out.stream().noneMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK||i.has(Channel.HOTBAR)),"production callback must preserve Net's worn wing");
        r.tick(2);assertTrue(r.offer.initialized());assertEquals(AirSmash.GLIDE_NO,r.slot.glideSwap(r.f.s),"even initialized pending dive is not a committed combat owner");
    }
    @Test void actualMountPredicateAllowsOwnerContinuationButKeepsBothSituationMountsExclusive(){
        for(boolean avoiding:new boolean[]{false,true})for(boolean continuing:new boolean[]{false,true}){
            boolean escape=EngageSlot.mountAllowed(true,avoiding,continuing,true,false);
            boolean normal=EngageSlot.mountAllowed(false,avoiding,continuing,true,false);
            assertFalse(escape&&normal);assertEquals(continuing,escape||normal);
            assertEquals(avoiding&&continuing,escape);
            assertFalse(EngageSlot.mountAllowed(true,avoiding,continuing,false,true));
            assertFalse(EngageSlot.mountAllowed(false,avoiding,continuing,false,true));
        }
    }
}
