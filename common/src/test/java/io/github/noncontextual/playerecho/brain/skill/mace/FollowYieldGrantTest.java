package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real sender + mounted receiver + arbiter, following the production Engage-before-Follow ordering. */
class FollowYieldGrantTest {
    static final class Rig {
        final FollowRouteTest route=new FollowRouteTest();final MaceSkillsTest f=route.f;
        final DiveTransferTest.CountingRng rng=new DiveTransferTest.CountingRng();
        final SkillContext context=new SkillContext(f.s,null,null,f.h,Purpose.ATTACK,rng);
        final MaceDive hook=new MaceDive(f.h,Rng.seeded(1));final MaceAir air=new MaceAir(f.tiers);
        final EngageSlot slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key,air.entry(MaceAir.Lift.ELYTRA),"elytra")),air,hook,f.h);
        final SkillRun mount=new SkillRun(slot,Purpose.ATTACK,Band.MAIN,0,0,Situation.ENGAGE);
        Object task="follow-7";String life="original",world="a";
        List<Intent> granted=List.of();
        Rig(){
            route.tick();f.s.self.onGround=false;f.s.self.gliding=true;
            f.s.self.pos=new Vec3(0,6,0);f.s.self.eye=new Vec3(0,6.4,0);
            f.s.mace.groundY=f.s.mace.targetGroundY=0;f.s.mace.chestHotbar=2;
            route.tick();assertTrue(route.lift.routing());f.s.self.fireworkBoostLeft=20;
            f.h.override("glideSmash.use",1);f.s.situation=Situation.ENGAGE;
            var target=new Snapshot.EnemyView();target.id=10;target.visible=true;
            target.pos=new Vec3(14,0,0);target.eye=new Vec3(14,1.62,0);f.s.targets.add(target);
            hook.routeKeys((source,born,s)->s.target()==null?null:new DiveTransfer.Key(born,life,world,new UUID(1,s.target().id),s.target().id,task));
            hook.routeFallback((source,s,out)->route.lift.yieldFallback(s,out));
            route.lift.handoff(hook::follow);
        }
        DiveTransfer offer(){return hook.routeOffer();}
        void frame(long now){
            f.s.tick=now;f.out.clear();
            boolean ownSender=offer()!=null&&hook.routeSource()==MaceDive.Source.FOLLOW;
            if(EngageSlot.mountAllowed(false,f.s.need==Need.AVOID,slot.busy(),false,route.lift.active()&&!ownSender))slot.tick(mount,context,f.out::add);
            if(!slot.busy())route.lift.tick(route.run,f.ctx,f.out::add);
        }
        void grant(long now,boolean blockLook){grant(now,blockLook?Channel.LOOK:null);}
        void grant(long now,Channel block){
            var intents=new ArrayList<>(f.out);
            IntentOwner blocker=new IntentOwner(){public Band band(){return Band.REFLEX;}public int regOrder(){return 0;}public void denied(Intent i){}};
            if(block!=null)intents.add(block==Channel.LOOK?Intent.of(blocker).put(Channel.LOOK,Aim.steady(Vec3.ZERO))
                    :Intent.of(blocker).put(Channel.MOVE_PLANAR,new Move(0,0)).plan(MoveGuard.Plan.flight("reflex")));
            var arb=new Arbiter();arb.resolve(now,intents,List.of(offer().receiver(),blocker));
            granted=new ArrayList<>(arb.granted());offer().granted(granted,now);
        }
        void head(long now){
            var token=offer();if(token==null)return;
            if(token.committed()){if(!token.key().equals(hook.routeKey(f.s)))token.cancel();return;}
            if(!token.matches(hook.routeKey(f.s),now)||!hook.routeValid(f.s)){slot.rejectNet(token);return;}
            if(!token.adopted())slot.adoptNet(token,hook.routeKey(f.s),now);
            else if(token.commit(hook.routeKey(f.s),now))assertTrue(route.lift.releaseDiveYield(f.s));
        }
        void prepare(){frame(2);assertNotNull(offer());assertTrue(route.lift.active());frame(3);}
        void adopt(){prepare();grant(3,false);head(4);assertTrue(offer().adopted());}
    }
    @Test void twoRealGrantsAndHeadConfirmationReleaseTheSenderBeforeTheSameRunStartsOnce(){
        var r=new Rig();r.prepare();var token=r.offer();var owner=token.receiver();
        assertTrue(r.route.lift.active());assertFalse(r.slot.busy());assertEquals(0,r.rng.calls);
        assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.route.run&&i.has(Channel.LOOK)),"the original source always submits a lower-priority safe fallback");
        r.grant(3,false);r.head(4);assertTrue(r.slot.busy());assertTrue(r.route.lift.active());
        r.frame(4);assertTrue(token.initialized());assertEquals(0,r.rng.calls);r.grant(4,false);r.head(5);
        assertTrue(token.committed());assertFalse(r.route.lift.active());assertEquals(0,r.route.lift.failures());
        r.frame(5);assertTrue(r.slot.busy());assertEquals(1,r.slot.picks().get("glideSmash"));assertTrue(r.rng.calls>0);
        assertTrue(r.f.out.stream().anyMatch(i->i.owner()==owner));
    }
    @Test void deniedLookOrMoveCannotLeaveHalfAReceiverOrRemoveTheSourcesActualFallback(){
        for(Channel blocked:new Channel[]{Channel.LOOK,Channel.MOVE_PLANAR}){
            var r=new Rig();r.prepare();var receiver=r.offer().receiver();r.grant(3,blocked);r.head(4);
            assertFalse(r.offer().adopted());assertTrue(r.route.lift.active());assertEquals(0,r.rng.calls);
            assertTrue(r.granted.stream().noneMatch(i->i.owner()==receiver),"critical receiver pose is atomic");
            Channel free=blocked==Channel.LOOK?Channel.MOVE_PLANAR:Channel.LOOK;
            assertTrue(r.granted.stream().anyMatch(i->i.owner()==r.route.run&&i.has(free)&&i.plan()!=null&&i.plan().flight()),"the source actually wins the remaining flight channel in this frame");
            assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));
        }
    }
    @Test void primedButDeniedReceiverStillHasTheRealSourceFallbackWhileItsSourceMountIsFrozen(){
        var r=new Rig();r.adopt();r.frame(4);r.grant(4,Channel.LOOK);r.head(5);
        assertTrue(r.route.lift.active());assertFalse(r.offer().committed());assertEquals(0,r.rng.calls);
        assertTrue(r.granted.stream().anyMatch(i->i.owner()==r.route.run&&i.has(Channel.MOVE_PLANAR)&&i.plan().flight()));
    }
    @Test void lostTargetBeforeTheFirstHeadKeepsTheActualRouteOwner(){
        var r=new Rig();r.prepare();r.grant(3,false);r.f.s.targets.clear();r.head(4);
        assertTrue(r.route.lift.active());assertFalse(r.slot.busy());assertNull(r.offer());
        assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));r.frame(4);
        assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.route.run&&i.has(Channel.LOOK)));
    }
    @Test void aNewTaskLifeOrWorldCannotReplayThePreparedOldFlight(){
        for(int boundary=0;boundary<3;boundary++){
            var r=new Rig();r.adopt();r.frame(4);r.grant(4,false);
            if(boundary==0)r.task="new-command";else if(boundary==1)r.life="replacement";else r.world="b";
            r.head(5);assertTrue(r.route.lift.active());assertFalse(r.slot.busy());assertNull(r.offer());
            assertEquals(0,r.rng.calls);assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));
        }
    }
    @Test void expiredSecondGrantRestoresSourceOutputInsteadOfLeavingAnUninitializedOwner(){
        var r=new Rig();r.adopt();var old=r.offer();r.frame(4);r.head(23);
        assertTrue(old.cancelled());assertFalse(r.slot.busy());assertTrue(r.route.lift.active());r.frame(24);
        assertTrue(r.f.out.stream().anyMatch(i->i.owner()==r.route.run&&i.has(Channel.LOOK)));
        assertEquals(0,r.rng.calls);
    }
    @Test void invalidationAfterCommitKeepsTheAcceptedOwnerForActualRecovery(){
        var r=new Rig();r.adopt();r.frame(4);r.grant(4,false);r.head(5);
        assertFalse(r.route.lift.active());r.task="new-command";r.head(6);r.frame(6);
        assertTrue(r.slot.busy());assertEquals("recover",r.air.phase());
        assertEquals(0,r.slot.picks().getOrDefault("glideSmash",0));
        assertTrue(r.f.out.stream().anyMatch(i->i.has(Channel.LOOK)));
    }
    @Test void losingTheLastMaceBeforeAcknowledgementCannotReleaseTheFlightSource(){
        var r=new Rig();r.prepare();r.grant(3,false);r.f.s.mace.mace=-1;r.head(4);
        assertTrue(r.route.lift.active());assertFalse(r.slot.busy());assertEquals(0,r.rng.calls);
    }
}
