package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlightLoiterTest {
    final MaceSkillsTest f=new MaceSkillsTest();
    final MaceAir air=new MaceAir(f.tiers);final FollowLift lift=new FollowLift(f.tiers,null);
    final DirectFlightEscape skill=new DirectFlightEscape(f.tiers,(a,b)->true);
    final SkillRun owner=new SkillRun(skill,Purpose.ESCAPE,Band.ESCAPE,0,0,Situation.ESCAPE);
    final FireworkRequest request=new FireworkRequest();
    boolean longRoute;
    final FlightContinuation c=new FlightContinuation(air,lift,s->new FlightContinuation.Plan(longRoute?List.of(new Vec3(50,16,0),new Vec3(90,0,0)):List.of(),new Vec3(0,0,0)));
    boolean safe=true;int checks;final Vec3 anchor=new Vec3(0,0,0);Vec3 currentAnchor=anchor;
    FlightLoiterTest(){
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.wearingElytra=f.s.mace.elytraUsable=true;
        f.s.self.pos=new Vec3(20,12,0);f.s.self.eye=new Vec3(20,13.62,0);f.s.self.vel=new Vec3(0,0,.5);
        f.s.mace.firework=3;f.s.mace.rocketStock=32;f.s.hpLow=true;f.s.lift.flightTurnTicks=angle->1;
        f.s.lift.taskKey=new Object();f.s.lift.contextKey=new Object();
        c.flightClear((a,b)->{checks++;return safe;}).flightEnvelope(body->{checks++;return safe;}).orbit(s->new FlightContinuation.OrbitSpec(currentAnchor,12,24,1,.5));
        air.continuation(c);lift.continuation(c);c.begin(owner,f.ctx,FlightContinuation.Source.DIRECT,0,300,request);
    }
    void step(long n){f.s.tick=n;f.out.clear();assertEquals(Status.RUNNING,c.tick(owner,f.ctx,f.out::add));}
    void advance(long until){long now=f.s.tick;while(now+4<until){now+=4;step(now);}step(until);}
    void body(){assertTrue(c.owns(owner));assertTrue(f.out.stream().allMatch(i->i.owner()==owner));assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)));assertTrue(f.out.stream().anyMatch(i->i.has(Channel.MOVE_PLANAR)));}
    @Test void lowHealthNearKnownAnchorCanLoiterWithFixedCenterHeightRadiusAndBoundedChecks(){
        step(0);assertEquals(FlightContinuation.Mode.LOITER,c.mode());body();assertSame(anchor,c.orbitAnchor());
        double radius=c.orbitRadius();int first=checks;assertTrue(first<=36+2*NetFlightSafety.MAX_SAMPLES);
        f.s.self.pos=new Vec3(19,11,2);f.s.self.eye=new Vec3(19,12.62,2);step(4);body();
        assertEquals(12,c.orbitCruiseY());assertEquals(radius,c.orbitRadius());assertEquals(300,c.deadline());
        assertTrue(checks-first<=2*NetFlightSafety.MAX_SAMPLES,"the full ring is not rescanned per decision");
    }
    @Test void eachSourceUsesTheDelegatedBodyForHandsAndReservesMatchingBoosts() {
        for (var source : FlightContinuation.Source.values()) {
            var probe = new FlightLoiterTest();
            probe.c.release();
            probe.skill.continuation(probe.c);
            probe.longRoute = true;
            var s = probe.f.s;
            s.self.fireworkBoostLeft = 1;
            assertTrue(probe.c.begin(probe.owner, probe.f.ctx, source, 0, 300, probe.request));
            probe.step(0);
            assertEquals(FlightContinuation.Mode.AIR_ROUTE, probe.c.mode());
            var declared = java.util.Set.of(Skill.Resource.HANDS);
            java.util.function.BooleanSupplier free = () -> switch (source) {
                case DIRECT -> probe.skill.held(declared, s).equals(MaceKit.STEERING);
                case AIR -> probe.air.steering(probe.owner, s);
                case FOLLOW -> probe.lift.held(declared, s).equals(MaceKit.STEERING);
            };
            assertTrue(free.getAsBoolean(), source.name());
            probe.request.submit(0, 32, 1, true);
            assertFalse(free.getAsBoolean());
            probe.request.reset();
            s.lift.taskKey = new Object();
            assertFalse(free.getAsBoolean());
        }
    }
    @Test void orbitKeepsAnActiveHandUntilPowerIsNeededAgain() {
        skill.continuation(c);
        f.s.self.fireworkBoostLeft = 1;
        step(0);
        assertEquals(FlightContinuation.Mode.LOITER, c.mode());
        assertTrue(c.steering(f.s));
        f.s.steeringOnly = f.s.self.usingItem = true;
        step(1);
        assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.MOUSE_R) || i.has(Channel.HOTBAR)));
        f.s.self.fireworkBoostLeft = 0;
        assertFalse(c.steering(f.s));
        f.s.steeringOnly = false;
        step(2);
        assertTrue(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.RELEASE));
        assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR)));
    }
    @Test void viableLongRouteStillWinsOverWaitingOrbit(){
        longRoute=true;c.orbit(s->{fail("viable route must keep priority");return null;});step(0);
        assertEquals(FlightContinuation.Mode.AIR_ROUTE,c.mode());
    }
    @Test void currentBodyObstructionAndResourceExhaustionStopOrbitWithoutDroppingOwner(){
        step(0);safe=false;step(4);assertNotEquals(FlightContinuation.Mode.LOITER,c.mode());body();
        safe=true;advance(40);assertEquals(FlightContinuation.Mode.LOITER,c.mode());
        f.s.mace.rocketStock=0;step(44);assertNotEquals(FlightContinuation.Mode.LOITER,c.mode());body();
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    @Test void inheritedPendingUseBlocksMoreHandsButNotOrbitBodyAndDeadlineIsNeverRenewed(){
        step(0);f.s.self.fireworkBoostLeft=20;request.submit(0,32,1,true);step(4);
        assertTrue(request.pending());body();assertFalse(f.out.stream().anyMatch(i->i.has(Channel.HOTBAR)||i.get(Channel.MOUSE_R)==Button.CLICK));
        step(301);assertNotEquals(FlightContinuation.Mode.LOITER,c.mode());body();assertEquals(300,c.deadline());
    }
    @Test void newOrbitRocketWaitsForNativeReceiptBeforeAnyFurtherHandUse(){
        step(0);f.s.self.pos=new Vec3(c.orbitRadius(),11,0);f.s.self.eye=f.s.self.pos.add(new Vec3(0,1.62,0));
        var course=OrbitCourse.course(f.s.self.pos,f.s.self.vel,anchor,12,1,Math.PI/8,4,2,c.orbitRadius(),1);
        f.s.self.yaw=(float)course.yaw();f.s.self.pitch=(float)course.pitch();
        step(4);assertTrue(request.pending());assertTrue(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
        step(5);assertTrue(request.pending());body();assertFalse(f.out.stream().anyMatch(i->i.has(Channel.HOTBAR)||i.get(Channel.MOUSE_R)==Button.CLICK));
        f.s.report.consumed="minecraft:firework_rocket";f.s.mace.rocketStock=31;f.s.self.fireworkBoostLeft=6;
        step(6);assertFalse(request.pending());body();assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    @Test void newTaskStopsOldOrbitImmediatelyAndStableDownStillOwnsCompletion(){
        step(0);f.s.lift.taskKey=new Object();step(4);assertNotEquals(FlightContinuation.Mode.LOITER,c.mode());body();
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
        f.s.self.onGround=true;f.s.self.gliding=false;step(5);step(6);
        f.s.tick=7;assertEquals(Status.FAILURE,c.tick(owner,f.ctx,x->{}));assertFalse(c.active());
    }
    @Test void tooSlowMotorOrMissingSpecCannotInventAnOrbitAndHealthRecoveryReselects(){
        f.s.lift.flightTurnTicks=angle->100;step(0);assertNotEquals(FlightContinuation.Mode.LOITER,c.mode());body();
        f.s.lift.flightTurnTicks=angle->1;advance(40);assertEquals(FlightContinuation.Mode.LOITER,c.mode());
        f.s.hpLow=false;step(44);assertEquals(FlightContinuation.Mode.SELECT,c.mode());body();
    }
    @Test void movingLeaderInvalidatesTheOldFixedCircleThenSelectsTheCurrentTaskWithoutChangingOwner(){
        step(0);Vec3 original=c.orbitAnchor();double height=c.orbitCruiseY();
        currentAnchor=new Vec3(3,0,0);step(4);
        assertEquals(FlightContinuation.Mode.LOITER,c.mode());assertSame(original,c.orbitAnchor());assertEquals(height,c.orbitCruiseY());
        currentAnchor=new Vec3(5,0,0);step(8);
        assertEquals(FlightContinuation.Mode.SELECT,c.mode());assertNull(c.orbitAnchor());body();assertEquals(300,c.deadline());
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
        advance(40);assertEquals(FlightContinuation.Mode.LOITER,c.mode());assertSame(currentAnchor,c.orbitAnchor());body();
    }
    @Test void withdrawnCurrentTaskEligibilityStopsOrbitDespiteUnchangedTaskIdentity(){
        step(0);c.orbit(s->null);step(4);
        assertEquals(FlightContinuation.Mode.SELECT,c.mode());assertNull(c.orbitAnchor());body();assertEquals(300,c.deadline());
    }
    @Test void eightTickCadenceExitsBeforeAnotherOrbitBodyOrRocketAndCannotReenterAtThatCadence(){
        step(0);int before=checks;step(8);
        assertNotEquals(FlightContinuation.Mode.LOITER,c.mode());body();
        assertTrue(checks-before<=1,"no six-tick orbit forecast can authorize another eight-tick hold");
        for(long tick=16;tick<=40;tick+=8)step(tick);
        assertNotEquals(FlightContinuation.Mode.LOITER,c.mode());assertEquals(300,c.deadline());
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    @Test void anAttachedRocketMayExpireAndAllBranchGeometrySharesTheOriginalCourseBudget(){
        step(0);f.s.self.fireworkBoostLeft=1;
        var point=expiryPoint(0,2);
        boolean[] hit={false};
        c.flightEnvelope(body->{checks++;if(body.contains(point)){hit[0]=true;return false;}return true;});
        int before=checks;step(4);
        assertTrue(hit[0],"the expiry branch obstruction must actually be queried, not hidden behind another exit");
        assertNotEquals(FlightContinuation.Mode.LOITER,c.mode(),"an unpowered post-expiry obstruction cannot be hidden by the all-powered trajectory");body();
        assertTrue(checks-before<=1+2*NetFlightSafety.MAX_SAMPLES);
    }
    @Test void intermediateExpiryIsCheckedRatherThanOnlyAllOrNoBoost(){
        step(0);f.s.self.fireworkBoostLeft=1;
        var point=expiryPoint(1,3);
        boolean[] hit={false};
        c.flightEnvelope(body->{checks++;if(body.contains(point)){hit[0]=true;return false;}return true;});
        int before=checks;step(4);
        assertTrue(hit[0],"the expiry branch obstruction must actually be queried, not hidden behind another exit");
        assertNotEquals(FlightContinuation.Mode.LOITER,c.mode());body();
        assertTrue(checks-before<=1+2*NetFlightSafety.MAX_SAMPLES);
    }
    @Test void commonBoostSpeedUsesOneBoundedEnvelopeProofInsteadOfExhaustingPointQueries(){
        f.s.self.vel=new Vec3(0,0,1.3);step(0);assertEquals(FlightContinuation.Mode.LOITER,c.mode());
        f.s.self.fireworkBoostLeft=1;int before=checks;step(4);
        assertEquals(FlightContinuation.Mode.LOITER,c.mode());body();
        assertEquals(1+NetFlightSafety.TICKS,checks-before,"one ground check plus six joint body envelopes");
        assertFalse(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK));
    }
    private Vec3 expiryPoint(int boost,int endTick){
        // Fixture uses an independently stepped actual-orientation trajectory, not controller output.
        double[] v={f.s.self.vel.x(),f.s.self.vel.y(),f.s.self.vel.z()};Vec3 at=f.s.self.pos;
        for(int tick=0;tick<endTick;tick++){
            Ballistics.glideStep(v,f.s.self.yaw,f.s.self.pitch);at=at.add(new Vec3(v[0],v[1],v[2]));
            if(tick<boost)Ballistics.fireworkStep(v,Ballistics.direction(f.s.self.yaw,f.s.self.pitch));
        }
        return at;
    }

}
