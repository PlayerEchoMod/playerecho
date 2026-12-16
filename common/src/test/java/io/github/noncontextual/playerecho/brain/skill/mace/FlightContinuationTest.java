package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlightContinuationTest {
    final MaceSkillsTest f=new MaceSkillsTest();
    final MaceAir air=new MaceAir(f.tiers).flightClear((a,b)->true);
    final FollowLift lift=new FollowLift(f.tiers,null);
    final DirectFlightEscape skill=new DirectFlightEscape(f.tiers,(a,b)->true).flightClear((a,b)->true);
    final SkillRun run=new SkillRun(skill,Purpose.ESCAPE,Band.ESCAPE,0,0,Situation.ESCAPE);
    FlightContinuationTest() {
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.wearingElytra=true;
        f.s.self.pos=new Vec3(0,12,0);f.s.self.eye=new Vec3(0,13.62,0);
        f.s.mace.elytraUsable=true;f.s.mace.firework=3;f.s.mace.fireworks=f.s.mace.rocketStock=32;
        f.s.mace.chestHotbar=5;f.s.mace.groundY=f.s.mace.targetGroundY=0;f.s.situation=Situation.IDLE;
        f.s.lift.taskKey=new Object();f.s.lift.contextKey=new Object();
    }
    void combatPreconditions() {
        assertTrue(f.s.target()!=null&&f.s.target().visible,"fixture needs the current actually visible legal target");
        assertTrue(Double.isFinite(f.s.mace.targetGroundY),"fixture must supply observed support beneath that target");
        assertTrue(MaceDive.netReady(f.s,f.h));assertTrue(ElytraFlight.diveLands(f.s));
        assertTrue(FlightContinuation.combatReady(f.s,f.ctx),"fixture must meet the original entry geometry/resources before testing continuation behavior");
    }
    FlightContinuation setup(java.util.function.Function<Snapshot,FlightContinuation.Plan> planner) {
        var c=new FlightContinuation(air,lift,planner).flightClear((a,b)->true);air.continuation(c);lift.continuation(c);skill.continuation(c);
        c.begin(run,f.ctx,FlightContinuation.Source.DIRECT,0,300,new FireworkRequest());return c;
    }
    @Test void healthyVisibleReachableTargetContinuesExistingAirControllerWithoutLanding() {
        f.s.self.pitch=65;f.s.self.yaw=0;combatPreconditions();
        var c=setup(s->{fail("combat-ready continuation must not replace combat with landing planning");return null;});
        assertEquals(Status.RUNNING,c.tick(run,f.ctx,f.out::add));assertEquals(FlightContinuation.Mode.AIR_COMBAT,c.mode());
        assertTrue(c.owns(run));assertFalse(air.phase().equals("recover"));assertTrue(f.out.stream().allMatch(i->i.owner()==run));
    }
    @Test void routeComesFromFreshPlannerAndRetainsOwnerAndDeadline() {
        f.s.targets.clear();var fresh=List.of(new Vec3(10,16,0),new Vec3(64,16,0),new Vec3(80,0,0));int[] calls={0};
        f.s.lift.route=List.of(new Vec3(-80,0,0));
        var c=setup(s->{calls[0]++;return new FlightContinuation.Plan(fresh,null);});
        c.tick(run,f.ctx,f.out::add);assertEquals(1,calls[0]);assertEquals(FlightContinuation.Mode.AIR_ROUTE,c.mode());
        assertTrue(lift.routing());assertEquals(300,c.deadline());assertTrue(f.out.stream().allMatch(i->i.owner()==run));
        c.begin(run,f.ctx,FlightContinuation.Source.AIR,1000,9999,new FireworkRequest());assertEquals(300,c.deadline());
    }
    @Test void hiddenTargetCannotBecomeAirCombatAndMissingSurfaceRetainsSearchOwner() {
        f.s.target().visible=false;var c=setup(s->new FlightContinuation.Plan(List.of(),null));
        c.tick(run,f.ctx,f.out::add);assertEquals(FlightContinuation.Mode.SAFETY_SEARCH,c.mode());
        // 期限 300 之后到 300 + OVERRUN 仍保着身体搜索（找不到落点不算完成）；过了就结束（x1 第 4 步：不再无限搜索）
        f.s.tick=300+FlightContinuation.OVERRUN;f.out.clear();assertEquals(Status.RUNNING,c.tick(run,f.ctx,f.out::add));assertTrue(c.owns(run));
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
        assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)));assertTrue(f.out.stream().anyMatch(i->i.has(Channel.MOVE_PLANAR)));
        f.s.tick=301+FlightContinuation.OVERRUN;assertEquals(Status.FAILURE,c.tick(run,f.ctx,x->{}));assertFalse(c.active());
    }
    /** 11-05 实机实例 A：跟随已持有续航时直飞逃生再申请 → 原先抛异常、兵被移出名单掉虚空；现在拒绝、原持有者不变，同一 run 再调照旧是阶段重选 */
    @Test void secondOwnerIsRefusedWithoutThrowingAndKeepsOriginalOwner() {
        var c=setup(s->new FlightContinuation.Plan(List.of(),null));
        var other=new SkillRun(lift,Purpose.ESCAPE,Band.COMMAND,1,0,Situation.ESCAPE);
        assertFalse(c.begin(other,f.ctx,FlightContinuation.Source.FOLLOW,0,300,new FireworkRequest()));
        assertTrue(c.owns(run));assertFalse(c.owns(other));assertTrue(c.from(FlightContinuation.Source.DIRECT));assertEquals(1,c.refusals());
        assertTrue(c.begin(run,f.ctx,FlightContinuation.Source.DIRECT,0,300,new FireworkRequest()));assertEquals(1,c.refusals());
        assertFalse(c.release(FlightContinuation.Source.FOLLOW),"release by a source that does not hold the flight is a no-op");assertTrue(c.owns(run));
        assertTrue(c.release(FlightContinuation.Source.DIRECT));assertFalse(c.active());
        assertTrue(c.begin(other,f.ctx,FlightContinuation.Source.FOLLOW,0,300,new FireworkRequest()),"after release the carrier is free for the next flight");
    }
    /** 11-05 实机实例 B：不在滑翔、不着地（挂在墙上）时空中恢复支原先恒 RUNNING；过期限 + OVERRUN 结束，跟随来源转为撤销（走自己的收尾） */
    @Test void airRecoveryBranchEndsAfterDeadlineOverrunAndRevokesTheFollowSource() {
        var c=new FlightContinuation(air,lift,s->new FlightContinuation.Plan(List.of(),null)).flightClear((a,b)->true);air.continuation(c);lift.continuation(c);
        var liftRun=new SkillRun(lift,Purpose.ESCAPE,Band.COMMAND,1,0,Situation.IDLE);
        assertTrue(c.begin(liftRun,f.ctx,FlightContinuation.Source.FOLLOW,0,100,new FireworkRequest()));
        f.s.self.gliding=false;f.s.self.onGround=false;f.s.targets.clear();
        for(long t=1;t<=100+FlightContinuation.OVERRUN;t++){f.s.tick=t;assertEquals(Status.RUNNING,c.tick(liftRun,f.ctx,x->{}),"tick "+t);}
        assertTrue(c.owns(liftRun));assertFalse(lift.revoked());
        f.s.tick=101+FlightContinuation.OVERRUN;assertEquals(Status.FAILURE,c.tick(liftRun,f.ctx,x->{}));
        assertFalse(c.active());assertTrue(lift.revoked(),"the follow source falls through to its own close-out");
    }
    @Test void taskChangeStopsOldRouteWithoutArrivalAndReleasesOnlyAfterStableActualDown() {
        f.s.targets.clear();var fresh=List.of(new Vec3(20,16,0),new Vec3(64,16,0),new Vec3(80,0,0));
        var c=setup(s->new FlightContinuation.Plan(fresh,new Vec3(0,0,0)));c.tick(run,f.ctx,x->{});
        f.s.lift.taskKey=new Object();f.s.tick=1;f.out.clear();assertEquals(Status.RUNNING,c.tick(run,f.ctx,f.out::add));
        assertEquals(FlightContinuation.Mode.GROUND_APPROACH,c.mode());assertTrue(c.owns(run));
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
        f.s.self.onGround=true;f.s.self.gliding=false;f.s.tick=2;assertEquals(Status.RUNNING,c.tick(run,f.ctx,x->{}));
        f.s.tick=3;assertEquals(Status.RUNNING,c.tick(run,f.ctx,x->{}));
        f.s.tick=4;assertEquals(Status.FAILURE,c.tick(run,f.ctx,x->{}));assertFalse(c.owns(run));assertFalse(lift.active());
    }
    @Test void delegatedEscapeOwnsItsMealInsteadOfTheDispatcherReleasingItEveryFrame() {
        f.s.self.pitch=65;f.s.self.yaw=0;combatPreconditions();
        var c=setup(s->new FlightContinuation.Plan(List.of(),null));c.tick(run,f.ctx,x->{});
        f.s.hpLow=true;f.s.situation=Situation.ESCAPE;f.s.need=Need.AVOID;f.s.needTags|=1L<<SituationTags.index("pressed");f.s.self.fireworkBoostLeft=20;
        f.s.inv.slots.put(ItemIds.HEAL,4);
        f.s.tick=1;c.tick(run,f.ctx,x->{});
        f.s.self.pos=new Vec3(0,12,-10);f.s.self.eye=new Vec3(0,13.62,-10);
        f.s.self.usingItem=f.s.self.activeConsumable=true;f.s.self.activeItem=ItemIds.GOLDEN_APPLE;
        f.s.situation=Situation.HEAL;f.s.need=Need.HEAL;f.s.target().visible=false;
        f.s.tick=2;f.out.clear();c.tick(run,f.ctx,f.out::add);
        assertTrue(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.HOLD));
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.RELEASE));
        assertTrue(c.owns(run));
    }
    @Test void sourceOccupancyDoesNotMasqueradeAsAnActiveDelegatedBody() {
        f.s.targets.clear();var fresh=List.of(new Vec3(12,16,0),new Vec3(64,16,0),new Vec3(80,0,0));
        var c=new FlightContinuation(air,lift,q->new FlightContinuation.Plan(fresh,null)).flightClear((a,b)->true);
        air.continuation(c);lift.continuation(c);
        var owner=new SkillRun(lift,null,Band.COMMAND,0,0,Situation.IDLE);
        c.begin(owner,f.ctx,FlightContinuation.Source.FOLLOW,0,300,new FireworkRequest());c.tick(owner,f.ctx,x->{});
        lift.handedOff(f.s);assertTrue(lift.active());assertFalse(lift.bodyActive());
        f.s.tick=1;f.out.clear();c.tick(owner,f.ctx,f.out::add);
        assertEquals(FlightContinuation.Mode.SELECT,c.mode());
        assertTrue(f.out.stream().anyMatch(q->q.has(Channel.LOOK)));assertTrue(f.out.stream().anyMatch(q->q.has(Channel.MOVE_PLANAR)));
    }
    @Test void voidReceiverRequiresBothActualBodyGrantsAndInheritsTheUnsettledClick() {
        f.s.targets.clear();f.s.self.fireworkBoostLeft=0;f.s.mace.rocketStock=31;
        var request=new FireworkRequest();request.submit(0,32,1,true);
        var c=new FlightContinuation(air,lift,q->new FlightContinuation.Plan(List.of(),null)).flightClear((a,b)->true);
        air.continuation(c);lift.continuation(c);
        c.begin(run,f.ctx,FlightContinuation.Source.DIRECT,0,300,request);
        var d=new io.github.noncontextual.playerecho.brain.skill.mobility.Descend(
                t->io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("descend").tier(String.valueOf(t)),
                io.github.noncontextual.playerecho.brain.skill.mobility.Descend.SILENT,
                io.github.noncontextual.playerecho.brain.skill.mobility.Descend.DiveHook.NONE);
        var receiver=new SkillRun(d,null,Band.ESCAPE,1,0,Situation.IDLE);
        f.s.descend.probed=f.s.descend.glideVoid=f.s.descend.wearingElytra=f.s.descend.elytraUsable=true;
        f.s.descend.safeAt=new Vec3(0,12,40);f.s.descend.voidTicks=100;f.s.descend.voidDeadline=150;
        f.s.descend.fireworkSlot=3;f.s.descend.fireworks=31;f.s.descend.fireworkFlight=1;
        boolean accepted=false;
        for(int n=1;n<25&&!accepted;n++) {
            f.s.tick=n;c.prepareTakeover(d,f.s);f.out.clear();c.tick(run,f.ctx,f.out::add);d.tick(receiver,f.ctx,f.out::add);
            var arb=new Arbiter();arb.resolve(n,f.out,java.util.List.of(run,receiver),false);
            var lookOnly=arb.granted().stream().filter(q->q.owner()==receiver&&q.has(Channel.LOOK)).toList();
            assertNull(c.confirmTakeover(lookOnly,f.s),"LOOK alone cannot discard the original run");
            var released=c.confirmTakeover(arb.granted(),f.s);
            if(released!=null){assertEquals(FlightContinuation.Source.DIRECT,released);accepted=true;}
        }
        assertTrue(accepted);assertFalse(c.active());assertTrue(request.pending(),"handoff preserves the exact unresolved ledger");
        f.s.tick++;f.out.clear();d.tick(receiver,f.ctx,f.out::add);
        assertFalse(f.out.stream().anyMatch(q->q.get(Channel.MOUSE_R)==Button.CLICK),"receiver must not spend another rocket while inherited consumption is unresolved");
        assertTrue(request.pending());
    }
    @Test void orderedReflexCannotStripWingOnTheFirstHiddenTargetExitOrLaterRouteAndSafety() {
        f.s.self.pitch=65;f.s.self.yaw=0;combatPreconditions();
        var c=setup(q->new FlightContinuation.Plan(List.of(new Vec3(12,16,0),new Vec3(64,16,0),new Vec3(80,0,0)),new Vec3(0,0,0)));
        c.tick(run,f.ctx,x->{});assertEquals(FlightContinuation.Mode.AIR_COMBAT,c.mode());
        f.s.target().visible=false;f.s.target().inReach=f.s.target().crosshair=false;
        var other=new Snapshot.EnemyView();other.id=2;other.visible=true;other.pos=new Vec3(0,0,2);other.eye=new Vec3(0,1.62,2);f.s.mace.others.add(other);
        f.s.self.pos=new Vec3(0,7,0);f.s.self.eye=new Vec3(0,8.62,0);f.s.self.vel=new Vec3(0,-1,0);f.s.self.pitch=0;
        var old=new AirSmash(q->0,()->false,q->Double.NaN,()->false).glideSwap(q->1);
        var reflex=new AirSmash(q->0,()->false,q->Double.NaN,()->c.protectsBody(f.s)).glideSwap(q->c.glideSwap(q,1));
        var reflectOwner=new SkillRun(reflex,null,Band.STRIKE,0,0,Situation.IDLE);
        assertTrue(f.s.self.gliding&&f.s.mace.wearingElytra&&f.s.mace.chestHotbar>=0);
        assertTrue(MaceKit.tier(f.h,"armorSwap")>=1);assertFalse(f.s.self.usingItem);
        assertNotNull(MaceKit.contact(f.s,2,6,2.9,e->e.id!=1),"fixture must expose the visible secondary enemy in the host's real contact-candidate channel");
        f.s.tick=1;f.out.clear();old.tick(reflectOwner,f.ctx,f.out::add);
        assertTrue(f.out.stream().anyMatch(q->q.get(Channel.MOUSE_R)==Button.CLICK),"control must really issue the old anticipatory chest USE");
        for(long now:new long[]{1,2,301}) {
            f.s.tick=now;f.out.clear();assertTrue(c.protectsBody(f.s));
            reflex.tick(reflectOwner,f.ctx,f.out::add);c.tick(run,f.ctx,f.out::add);
            var arb=new Arbiter();arb.resolve(now,f.out,List.of(reflectOwner,run),false);
            assertFalse(arb.granted().stream().anyMatch(q->q.owner()==reflectOwner&&q.get(Channel.MOUSE_R)==Button.CLICK));
            assertTrue(arb.granted().stream().anyMatch(q->q.owner()==run&&q.has(Channel.LOOK)));
            assertTrue(arb.granted().stream().anyMatch(q->q.owner()==run&&q.has(Channel.MOVE_PLANAR)));
        }
        assertTrue(c.owns(run));assertNotEquals(FlightContinuation.Mode.AIR_COMBAT,c.mode());
    }
    @Test void protectingRouteBodyStillAllowsAnActuallyReachableFallingMaceHit() {
        f.s.targets.clear();var c=setup(q->new FlightContinuation.Plan(List.of(),new Vec3(0,0,0)));c.tick(run,f.ctx,x->{});
        var enemy=new Snapshot.EnemyView();enemy.id=1;enemy.visible=enemy.crosshair=enemy.inReach=true;
        enemy.pos=new Vec3(0,0,2);enemy.eye=new Vec3(0,1.62,2);f.s.targets.add(enemy);
        f.s.self.gliding=false;f.s.mace.wearingElytra=false;f.s.self.pos=new Vec3(0,1,0);f.s.self.eye=new Vec3(0,2.62,0);
        f.s.self.vel=new Vec3(0,-1,0);f.s.self.fallDistance=5;f.s.inv.selected=0;
        var reflex=new AirSmash(q->0,()->false,q->1.51,()->c.protectsBody(f.s)).glideSwap(q->c.glideSwap(q,AirSmash.GLIDE_ANY));
        var r=new SkillRun(reflex,null,Band.STRIKE,0,0,Situation.IDLE);f.out.clear();reflex.tick(r,f.ctx,f.out::add);
        assertTrue(f.out.stream().anyMatch(q->q.get(Channel.MOUSE_L)==Button.CLICK));
    }
    @Test void followReturnCommitmentSelectsAnchorRouteWithoutDroppingTheOwnerOrEnemy() {
        f.s.self.pitch=65;f.s.self.yaw=0;combatPreconditions();
        var c=setup(q->new FlightContinuation.Plan(List.of(new Vec3(12,16,0),new Vec3(64,16,0),new Vec3(80,0,0)),null));
        c.tick(run,f.ctx,x->{});assertEquals(FlightContinuation.Mode.AIR_COMBAT,c.mode());
        var enemy=f.s.target();f.s.combatDefendOnly=true;f.s.tick=1;f.out.clear();
        assertFalse(c.combatPermitted(f.s));assertFalse(FlightContinuation.combatReady(f.s,f.ctx));
        c.tick(run,f.ctx,f.out::add);assertEquals(FlightContinuation.Mode.SELECT,c.mode());assertTrue(c.owns(run));assertSame(enemy,f.s.target());
        f.s.tick=2;f.out.clear();c.tick(run,f.ctx,f.out::add);assertEquals(FlightContinuation.Mode.AIR_ROUTE,c.mode());
        assertTrue(f.out.stream().anyMatch(q->q.has(Channel.LOOK)));assertTrue(f.out.stream().allMatch(q->q.owner()==run));
    }
}
