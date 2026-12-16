package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.*;
import io.github.noncontextual.playerecho.brain.skill.mace.*;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Real Brain tick/arbitration, real EngageSlot/FollowLift, and the same gates used by MacePack. */
class FlightContinuationMountTest {
    interface Step { Status tick(SkillRun r,SkillContext c,IntentSink out); }
    static Skill mounted(String id,Step step) {
        return new Skill() {
            public String id(){return id;} public Set<Purpose> purposes(){return Set.of();}
            public boolean ready(SkillContext c){return true;} public double suitability(SkillContext c){return 1;}
            public Range effectiveRange(SkillContext c){return new Range(0,0);}
            public SkillRun start(SkillContext c){throw new UnsupportedOperationException();}
            public Interruptibility interruptibility(SkillRun r){return Interruptibility.NEVER;}
            public Status tick(SkillRun r,SkillContext c,IntentSink out){return step.tick(r,c,out);}
        };
    }
    static final class Host implements BrainHost {
        final FlightContinuation.Source source;
        final ResolvedProfile h=io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
            io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(ContentRegistry.get().unit("null","commander"),Rng.seeded(7),
                io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()),7),Rng.seeded(8)).profile();
        final TierTable tiers=t->ContentRegistry.get().skill("mace").tier(String.valueOf(t));
        final Rng rng=Rng.seeded(1);final MaceAir air=new MaceAir(tiers).flightClear((a,b)->true);
        final FollowLift lift=new FollowLift(tiers,null).escape(AirEscape.flight((a,b)->true).flightClear((a,b)->true));
        final MaceDive hook=new MaceDive(h,rng);
        final EngageSlot slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key,air.entry(MaceAir.Lift.ELYTRA),"elytra")),air,hook,h);
        final DirectFlightEscape direct=new DirectFlightEscape(tiers,(a,b)->true).flightClear((a,b)->true);
        final EscapeSlot escape=new EscapeSlot(new SoldierPearlEscape(new WindPearlEscape(q->-1,q->-1,q->0)),()->false);
        final Descend descend=new Descend(t->ContentRegistry.get().skill("descend").tier(String.valueOf(t)),Descend.SILENT,Descend.DiveHook.NONE);
        final Object task=new Object(),world=new Object(),life=new Object();
        final FlightContinuation continuation;
        Snapshot s;List<Intent> grants=List.of();RuntimeException failed;int liftMountTicks,plans;long lastTick;
        boolean voidHazard,afterLanding,combatTarget,defendOnly,loiterMode;int sourceTicks,groundFollowTicks;long episodeAt=-1,elapsed;
        final List<String> liftMountEvents=new ArrayList<>();int ownedLiftMountTicks;
        Host(FlightContinuation.Source source) {
            this.source=source;
            for(String atom:List.of("glide","firework","maceSmash","armorSwap","quickSwap"))h.override("tier."+atom,3);
            h.override("airEscape.glide",1);h.override("airEat.glide",1);h.override("elytra.steepScale",0);
            h.override("glideSmash.use",1);h.override("dive.boost.use",0);
            continuation=new FlightContinuation(air,lift,q->{plans++;if(loiterMode)return new FlightContinuation.Plan(List.of(),new Vec3(0,0,0));return new FlightContinuation.Plan(
                List.of(new Vec3(12,16,0),new Vec3(64,16,0),new Vec3(80,0,0)),new Vec3(0,0,0));}).flightClear((a,b)->true).flightEnvelope(body->true);
            continuation.orbit(q->loiterMode?new FlightContinuation.OrbitSpec(new Vec3(0,0,0),12,24,1,.5):null);
            air.continuation(continuation);lift.continuation(continuation).dive(hook::dive);direct.continuation(continuation);
            escape.flight(new EscapeSlot.Candidate(direct.id(),direct),()->source==FlightContinuation.Source.DIRECT&&!slot.busy()&&!lift.active()&&!descend.active());
            if(source==FlightContinuation.Source.AIR)hook.offer();
        }
        public String name(){return "continuation-mount";}public Prep prepare(){return Prep.DECIDE;}
        public boolean far(){return false;}public void backfill(){}
        public void fail(RuntimeException e){failed=e;}public void flush(IntentSink o){}
        public void snapshot(Snapshot x,long tick) {
            s=x;lastTick=tick;x.tick=tick;x.targets.clear();elapsed=episodeAt<0?tick:tick-episodeAt;
            x.self.pos=new Vec3(0,12,elapsed>=2?10:0);x.self.eye=x.self.pos.add(new Vec3(0,1.62,0));x.self.vel=new Vec3(0,-.05,.2);
            x.self.onGround=source==FlightContinuation.Source.FOLLOW&&elapsed==0||afterLanding;
            x.self.gliding=!x.self.onGround;x.self.hp=20;x.self.yaw=0;x.self.pitch=-10;x.self.fireworkBoostLeft=voidHazard?0:20;
            x.mace.probed=x.mace.elytraUsable=x.mace.wearingElytra=true;x.mace.mace=source==FlightContinuation.Source.DIRECT?-1:0;
            x.mace.elytraHotbar=2;x.mace.firework=3;x.mace.rocketStock=x.mace.fireworks=32;x.mace.headroom=40;x.mace.groundY=x.mace.targetGroundY=0;x.mace.chestHotbar=5;
            x.inv.cursorEmpty=true;x.inv.slotLock=0;x.lift.taskKey=task;x.lift.contextKey=world;x.lift.lifeKey=life;
            x.lift.wanted=source!=FlightContinuation.Source.DIRECT&&!afterLanding;x.lift.goal=x.lift.leader=new Vec3(80,0,0);x.lift.route=List.of(new Vec3(12,16,0),new Vec3(64,16,0),x.lift.goal);
            x.situation=elapsed==1?Situation.ESCAPE:Situation.IDLE;x.hpLow=elapsed==1||loiterMode&&elapsed>=2;
            if(loiterMode)x.lift.flightTurnTicks=angle->1;
            if(source==FlightContinuation.Source.AIR&&elapsed<=1||combatTarget) {
                var t=new Snapshot.EnemyView();t.id=1;t.visible=true;t.pos=new Vec3(0,0,combatTarget?12:20);t.eye=t.pos.add(new Vec3(0,1.62,0));x.targets.add(t);
            }
            x.descend.probed=true;x.descend.glideVoid=voidHazard&&!afterLanding;x.descend.voidTicks=100;x.descend.voidDeadline=150;
            x.descend.safeAt=new Vec3(0,0,28);x.descend.wearingElytra=x.descend.elytraUsable=true;
            x.descend.fireworkSlot=3;x.descend.fireworks=32;x.descend.fireworkFlight=1;x.descend.rocketBoost=!voidHazard;
            if(combatTarget)x.self.pitch=65;
            x.self.chestSlot="minecraft:elytra";x.combatDefendOnly=defendOnly;
            // sword_092 D1：夹具没有回血手段，避险的拉开做法要近处有自己人才可行
            x.host.mateNear=true;
            if(afterLanding){x.self.pos=new Vec3(0,0,28);x.self.eye=new Vec3(0,1.62,28);x.self.fireworkBoostLeft=0;x.descend.groundY=0;}
        }
        /** 本宿主的挂载不标角色：Brain 选不出主技能，需要层也按满血判。第 1 tick 由这里代需要层给避险，直飞来源再代候选集选直飞（首个挂载门里、在任何 tick 之前） */
        void drive(){if(elapsed!=1)return;s.need=Need.AVOID;s.needTags|=1L<<SituationTags.index("pressed");if(source==FlightContinuation.Source.DIRECT)s.primary=direct.id();}
        boolean prepareGate(){drive();continuation.prepareTakeover(descend,s);return true;}
        /** 门表事实 SLOT_SIT 的镜像（同 SoldierHost）：续做中保留开始时的分流键 */
        final FlightMountGate.Sit sit=new FlightMountGate.Sit();
        boolean engageGate(boolean escaping) {
            prepareGate();boolean key=sit.of(FlightMountGate.continuing(continuation,slot.busy()),SituationTags.pressedAvoid(s));
            return FlightMountGate.engage(continuation,escaping,key,slot.busy(),false,lift.active(),false,escape.busy(),descend.active(),false);
        }
        public List<Mount> skills() {
            Skill directMount=mounted(escape.id(),(r,c,o)->{sourceTicks++;return escape.tick(r,c,o);});
            Skill engageMount=mounted(slot.id(),(r,c,o)->{sourceTicks++;return slot.tick(r,c,o);});
            Skill liftMount=mounted(lift.id(),(r,c,o)->{
                liftMountTicks++;
                boolean ownedBefore=continuation.active();
                liftMountEvents.add("before tick="+s.tick+" expectedSource="+source+" active="+continuation.active()+" from="
                        +java.util.Arrays.stream(FlightContinuation.Source.values()).filter(continuation::from).toList()+" ownsMount="+continuation.owns(r)
                        +" owner="+ownerDiagnostic(continuationOwner(continuation))+" body="+lift.bodyActive()+" wanted="+s.lift.wanted+" slot="+slot.state()+" direct="+escape.busy());
                var status=lift.tick(r,c,o);
                if(ownedBefore||continuation.active())ownedLiftMountTicks++;
                liftMountEvents.add("after tick="+s.tick+" active="+continuation.active()+" ownsMount="+continuation.owns(r)+" body="+lift.bodyActive()+" status="+status);
                return status;
            });
            Skill follow=mounted("groundFollow",(r,c,o)->{groundFollowTicks++;o.submit(Intent.of(r).put(Channel.MOVE_PLANAR,new Move(1,0)));return Status.RUNNING;});
            // Actual mace ordering: escape -> Descend -> recovery -> escape-slot -> engage-slot -> FollowLift.
            return List.of(new Mount(directMount,Band.ESCAPE,null,h,rng).gated(()->prepareGate()&&FlightMountGate.direct(continuation)),
                new Mount(descend,Band.ESCAPE,null,h,rng).gated(()->voidHazard||descend.active()),
                new Mount(engageMount,Band.MAIN,null,h,rng).gated(()->engageGate(true)),
                new Mount(engageMount,Band.MAIN,null,h,rng).gated(()->engageGate(false)),
                new Mount(liftMount,Band.COMMAND,null,h,rng).gated(()->prepareGate()&&FlightMountGate.lift(continuation,false,slot.busy()||escape.busy(),false,descend.active(),false)),
                new Mount(follow,Band.COMMAND,null,h,rng).gated(()->s.self.onGround&&!slot.busy()&&!escape.busy()&&!lift.active()&&!descend.active()&&!continuation.active()));
        }
        public void write(List<Intent> granted) {
            grants=List.copyOf(granted);
            var old=continuation.confirmTakeover(granted,s);
            if(old==FlightContinuation.Source.AIR)slot.abort();
            if(old==FlightContinuation.Source.DIRECT)escape.abort();
        }
        void assertBody() {
            assertTrue(grants.stream().anyMatch(i->i.has(Channel.LOOK)),"missing LOOK tick "+lastTick);
            assertTrue(grants.stream().anyMatch(i->i.has(Channel.MOVE_PLANAR)),"missing MOVE tick "+lastTick);
        }
    }
    void tick(Brain brain,long n){brain.tick(n,new long[6],false);}
    @Test void actualEngageMountKeepsDispatchingAfterItsDelegateLiftBecomesActive() {
        var host=new Host(FlightContinuation.Source.AIR);var brain=new Brain(host);
        for(int n=0;n<=4;n++){tick(brain,n);if(n>=2)host.assertBody();}
        assertTrue(host.continuation.active());assertTrue(host.continuation.from(FlightContinuation.Source.AIR));
        assertEquals(FlightContinuation.Mode.AIR_ROUTE,host.continuation.mode());assertTrue(host.lift.bodyActive());
        assertEquals(0,host.liftMountTicks,"delegate's own mount must never tick alongside the source");
        // 过了来源期限（≈900）、还没到期限 + OVERRUN：仍经来源挂载调度；过了 OVERRUN 结束（x1 第 4 步）
        int before=host.sourceTicks;tick(brain,920);assertTrue(host.sourceTicks>before);host.assertBody();
        assertNotEquals(FlightContinuation.Mode.AIR_ROUTE,host.continuation.mode(),"source deadline must remain reachable through its mount");
        tick(brain,1001);assertFalse(host.continuation.active(),"deadline + OVERRUN ends the continuation instead of searching forever");
    }
    @Test void engageScopeLeavesTheActualContinuationOwnerToReturnToItsCurrentAnchor() {
        var host=new Host(FlightContinuation.Source.AIR);var brain=new Brain(host);
        for(int n=0;n<=4;n++)tick(brain,n);
        assertEquals(FlightContinuation.Mode.AIR_ROUTE,host.continuation.mode());
        host.combatTarget=true;tick(brain,5);tick(brain,6);
        assertEquals(FlightContinuation.Mode.AIR_COMBAT,host.continuation.mode(),"exercise the actual Engage source before return commitment");
        var owner=host.grants.stream().filter(i->i.has(Channel.LOOK)).findFirst().orElseThrow().owner();
        host.defendOnly=true;tick(brain,7);host.assertBody();
        assertEquals(FlightContinuation.Mode.SELECT,host.continuation.mode());
        assertFalse(host.slot.state().contains("taskRecover"));
        tick(brain,8);host.assertBody();
        assertEquals(FlightContinuation.Mode.AIR_ROUTE,host.continuation.mode());
        assertTrue(host.continuation.from(FlightContinuation.Source.AIR));assertTrue(host.slot.busy());
        assertEquals(0,host.liftMountTicks,"the original source must keep dispatching its borrowed route controller");
        assertTrue(host.grants.stream().allMatch(i->i.owner()==owner),"same source run retains all flight grants");
    }
    private static String ownerDiagnostic(IntentOwner owner){
        if(owner==null)return "null";
        return owner instanceof SkillRun run?run.skill.id()+"@"+System.identityHashCode(run)+"/start="+run.startTick+"/band="+run.band()+"/reg="+run.regOrder()
                :owner.getClass().getName()+"@"+System.identityHashCode(owner);
    }
    private static IntentOwner continuationOwner(FlightContinuation c){
        try{var field=FlightContinuation.class.getDeclaredField("owner");field.setAccessible(true);return (IntentOwner)field.get(c);}
        catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
    }
    @Test void allActualSourceMountsKeepTickingTheSameOwnerDuringOrbit(){
        for(var source:FlightContinuation.Source.values()){
            var host=new Host(source);host.loiterMode=true;var brain=new Brain(host);
            for(int n=0;n<=4;n++)tick(brain,n);
            assertEquals(FlightContinuation.Mode.LOITER,host.continuation.mode(),"actual source must reach its same-owner orbit: "+source);
            assertTrue(host.continuation.from(source));host.assertBody();
            var owner=host.grants.stream().filter(i->i.has(Channel.LOOK)).findFirst().orElseThrow().owner();
            int before=host.sourceTicks+host.liftMountTicks;
            for(int n=5;n<=9;n++){
                tick(brain,n);host.assertBody();
                assertTrue(host.grants.stream().allMatch(i->i.owner()==owner),"source="+source+" n="+n+" captured="+ownerDiagnostic(owner)
                        +" active="+ownerDiagnostic(continuationOwner(host.continuation))+" mode="+host.continuation.mode()+" grants="
                        +host.grants.stream().map(i->ownerDiagnostic(i.owner())+" channels="+i.channels()+" plan="+(i.plan()==null?"none":i.plan().why())).toList());
            }
            assertTrue(host.sourceTicks+host.liftMountTicks>before);assertNull(host.failed);
            if(source!=FlightContinuation.Source.FOLLOW)assertEquals(0,host.ownedLiftMountTicks,"borrowed FollowLift is never mounted alongside orbit owner source="+source+" events="+host.liftMountEvents);
        }
    }
    @Test void sourceFollowKeepsItsMountButBorrowedBodyCannotYieldToAnotherOwner() {
        var host=new Host(FlightContinuation.Source.FOLLOW);var brain=new Brain(host);
        for(int n=0;n<=4;n++)tick(brain,n);
        assertTrue(host.continuation.from(FlightContinuation.Source.FOLLOW));assertEquals(FlightContinuation.Mode.AIR_ROUTE,host.continuation.mode());
        assertTrue(host.liftMountTicks>=4);host.assertBody();
        // A public source-occupancy flag may remain true after the borrowed body ends; the body predicate is independent.
        assertTrue(host.lift.bodyActive());assertFalse(host.hook.takeYield());
        host.combatTarget=true;tick(brain,5);host.assertBody();assertFalse(host.hook.takeYield());
        assertEquals(FlightContinuation.Mode.SELECT,host.continuation.mode());
        assertTrue(new MaceDive(host.h,Rng.seeded(3)).dive(host.s),"the original cross-owner hook would have qualified");
        tick(brain,6);assertEquals(FlightContinuation.Mode.AIR_COMBAT,host.continuation.mode());host.assertBody();
        assertTrue(host.grants.stream().filter(i->i.has(Channel.LOOK)).allMatch(i->((SkillRun)i.owner()).skill.id().equals(host.lift.id())));
    }
    @Test void airAndDirectVoidTakeoverClearOnlyAfterRealReceiverGrantsAndPermitAnotherEpisode() {
        for(var source:List.of(FlightContinuation.Source.AIR,FlightContinuation.Source.DIRECT)) {
            var host=new Host(source);var brain=new Brain(host);for(int n=0;n<=4;n++)tick(brain,n);
            assertTrue(host.continuation.from(source));host.voidHazard=true;
            int n=5;for(;n<40&&host.continuation.active();n++){tick(brain,n);host.assertBody();}
            assertFalse(host.continuation.active(),"accepted Descend must detach the old owner "+source);
            assertTrue(host.grants.stream().anyMatch(i->i.has(Channel.LOOK)&&((SkillRun)i.owner()).skill.id().equals(host.descend.id())));
            assertTrue(host.grants.stream().anyMatch(i->i.has(Channel.MOVE_PLANAR)&&((SkillRun)i.owner()).skill.id().equals(host.descend.id())));
            assertFalse(host.slot.busy());assertFalse(host.escape.busy());assertFalse(host.lift.active());
            host.afterLanding=true;host.voidHazard=false;for(int end=n+30;n<end;n++)tick(brain,n);
            assertFalse(host.continuation.active());assertNull(host.failed);
            assertTrue(host.groundFollowTicks>0,"ordinary host FOLLOW must regain a mount after landing");
            // A second actual EngageSlot/EscapeSlot episode must not encounter the abandoned owner.
            host.afterLanding=false;host.episodeAt=n;
            if(source==FlightContinuation.Source.AIR)host.hook.offer();
            for(int end=n+5;n<end;n++)tick(brain,n);
            assertTrue(host.continuation.from(source));assertNull(host.failed);

        }
    }
}
