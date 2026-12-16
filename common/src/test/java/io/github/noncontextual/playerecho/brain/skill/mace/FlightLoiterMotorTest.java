package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.control.AimModel;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlightLoiterMotorTest {
    private static FlightLoiterTest attachedRig(){
        var r=new FlightLoiterTest();r.f.s.self.pos=new Vec3(0,20,24);r.f.s.self.eye=new Vec3(0,20.4,24);
        r.f.s.self.vel=new Vec3(0,0,1);r.f.s.self.yaw=-90;r.f.s.self.pitch=0;r.f.s.self.fireworkBoostLeft=1;r.f.s.lift.flightTurnTicks=angle->2;
        r.c.orbit(s->new FlightContinuation.OrbitSpec(r.anchor,20,24,1,1));return r;
    }
    private static FlightLoiterTest clickRig(){
        var r=new FlightLoiterTest();r.f.s.self.pos=new Vec3(24,10.5,-2);r.f.s.self.eye=new Vec3(24,10.9,-2);
        r.f.s.self.vel=new Vec3(0,0,.5);r.f.s.self.yaw=0;r.f.s.self.pitch=(float)-Math.toDegrees(Math.atan2(1.5,6));
        r.c.orbit(s->new FlightContinuation.OrbitSpec(r.anchor,12,24,1,1));return r;
    }
    private static List<Intent> grants(FlightLoiterTest r,List<Intent> proposals,SkillRun... owners){
        var arbiter=new Arbiter();arbiter.resolve(r.f.s.tick,proposals,List.of(owners));return new ArrayList<>(arbiter.granted());
    }
    private static boolean pose(List<Intent> intents){return intents.stream().anyMatch(i->i.plan()!=null&&FlightContinuation.LOITER_BODY.equals(i.plan().why())&&i.has(Channel.LOOK)&&i.has(Channel.MOVE_PLANAR));}
    private static boolean rocket(List<Intent> intents){return intents.stream().anyMatch(i->i.plan()!=null&&FlightContinuation.LOITER_ROCKET.equals(i.plan().why())&&i.get(Channel.MOUSE_R)==Button.CLICK);}
    private static FlightContinuation.MotorDecision motor(FlightLoiterTest r,SkillRun owner,double yaw,double pitch,boolean rocket){
        var s=r.f.s;return r.c.guardOrbitMotor(owner,s.tick,true,false,s.self.pos,s.self.vel,s.self.yaw,s.self.pitch,yaw,pitch,rocket);
    }
    private static List<Vec3> poweredPositions(Vec3 position,Vec3 velocity,double yaw,double pitch){
        var points=new ArrayList<Vec3>();double[] v={velocity.x(),velocity.y(),velocity.z()};
        for(int tick=0;tick<6;tick++){
            Ballistics.glideStep(v,yaw,pitch);position=position.add(new Vec3(v[0],v[1],v[2]));points.add(position);
            Ballistics.fireworkStep(v,Ballistics.direction(yaw,pitch));
        }
        return points;
    }
    @Test void anActualAimModelIntermediateHeadingOutsideBothOldForecastsIsRejectedBeforeNativeInput(){
        var r=attachedRig();r.f.s.self.vel=new Vec3(0,0,.1);r.f.s.self.yaw=-100;
        // Actual tier3 coefficients; speed .45 and sensitivity .45 are legal per-unit values.
        // Gaussian-at-mean isolates the geometric hole rather than relying on an extreme random error.
        var model=new AimModel(new AimModel.Params(1,1.7,10,.06,.06,.02,1,1,3,.15,.6,10,.45,AimModel.quantum(.45)),Rng.Centre.RNG);
        r.f.s.lift.flightTurnTicks=model::turnTicks;
        var target=OrbitCourse.course(r.f.s.self.pos,r.f.s.self.vel,r.anchor,20,1,Math.PI/24,4,4,24,1);
        var actual=model.step(-100,0,(float)target.yaw(),(float)target.pitch(),0,true);
        var old=FlightEnvelope.predict(r.f.s.self.pos,r.f.s.self.vel,FlightEnvelope.Boost.ATTACHED,
                new FlightEnvelope.Heading(-100,0),new FlightEnvelope.Heading(target.yaw(),target.pitch()));
        var points=poweredPositions(r.f.s.self.pos,r.f.s.self.vel,actual[0],actual[1]);
        var obstacle=points.get(3).add(new Vec3(-.29,.2,-.29));
        assertTrue(old.slices().stream().noneMatch(b->b.contains(obstacle)),"old fixed-endpoint certificate misses the actual motor path entirely");
        r.c.flightEnvelope(body->!body.contains(obstacle));r.step(0);assertEquals(FlightContinuation.Mode.LOITER,r.c.mode());
        assertTrue(pose(grants(r,r.f.out,r.owner)));long draws=Rng.DRAWS[0];
        var result=motor(r,r.owner,actual[0],actual[1],false);
        assertFalse(result.accepted());assertTrue(result.holdCurrent());assertTrue(result.currentCertified());assertEquals(-100,result.yaw());
        assertEquals(FlightContinuation.Mode.SELECT,r.c.mode());assertTrue(r.c.owns(r.owner));assertEquals(300,r.c.deadline());assertEquals(draws,Rng.DRAWS[0]);
    }
    @Test void postMotorUsesTheSameGlobalBudgetAndRunsOnlyOnceForTheDecision(){
        var r=clickRig();r.step(0);var actual=grants(r,r.f.out,r.owner);assertTrue(pose(actual));assertTrue(rocket(actual));
        long draws=Rng.DRAWS[0];var result=motor(r,r.owner,12,r.f.s.self.pitch,true);
        assertTrue(result.accepted());assertEquals(12,result.queries());assertEquals(41,result.postSteps());
        assertTrue(result.cells()<=FlightEnvelope.Budget.MAX_CELLS);assertTrue(result.paddedCells()<=FlightEnvelope.Budget.MAX_PADDED_CELLS);assertEquals(draws,Rng.DRAWS[0]);
        assertNull(motor(r,r.owner,180,80,true),"a consumed ticket does not start another unbounded world scan");
        assertSame(result,r.c.lastOrbitMotor());assertTrue(r.request.pending(),"a granted and validated click still awaits actual native feedback");
    }
    @Test void freshRocketAlongActualMotorHeadingCannotBorrowTheCurrentOnlyStartupCertificate(){
        var r=clickRig();var s=r.f.s;
        var oldBody=FlightEnvelope.predict(s.self.pos,s.self.vel,FlightEnvelope.Boost.NONE,new FlightEnvelope.Heading(0,s.self.pitch));
        var oldPower=FlightEnvelope.predict(s.self.pos,s.self.vel,FlightEnvelope.Boost.STARTING,new FlightEnvelope.Heading(0,s.self.pitch));
        var witness=poweredPositions(s.self.pos,s.self.vel,12,s.self.pitch).stream().map(p->p.add(new Vec3(-.29,.2,0)))
                .filter(p->oldBody.slices().stream().noneMatch(b->b.contains(p))&&oldPower.slices().stream().noneMatch(b->b.contains(p))).findFirst().orElseThrow();
        r.c.flightEnvelope(body->!body.contains(witness));r.step(0);assertEquals(FlightContinuation.Mode.LOITER,r.c.mode());
        var granted=grants(r,r.f.out,r.owner);assertTrue(pose(granted));assertTrue(rocket(granted));assertTrue(r.request.pending());
        var result=motor(r,r.owner,12,s.self.pitch,true);
        assertFalse(result.accepted());assertTrue(result.dropRocket());assertTrue(result.currentCertified());assertFalse(r.request.pending(),"same-decision rejected USE must not masquerade as an outstanding native launch");
        assertTrue(result.queries()<=12);assertTrue(r.c.owns(r.owner));assertEquals(300,r.c.deadline());
    }
    @Test void deniedAtomicLoiterPoseKeepsARealHigherPriorityReflexAndRetractsOnlyItsOwnFreshRocket(){
        var r=clickRig();r.step(0);var reflex=new SkillRun(r.skill,Purpose.ESCAPE,Band.REFLEX,1,0,Situation.ESCAPE);
        var proposed=new ArrayList<>(r.f.out);proposed.add(Intent.of(reflex).put(Channel.LOOK,Aim.steady(new Vec3(25,10,0))));
        var granted=grants(r,proposed,r.owner,reflex);assertFalse(pose(granted));assertTrue(rocket(granted));
        assertTrue(granted.stream().anyMatch(i->i.owner()==reflex&&i.has(Channel.LOOK)));
        var result=motor(r,null,75,10,true);assertFalse(result.accepted());assertFalse(result.holdCurrent(),"do not replace the legitimate competing reflex's actual LOOK");
        assertTrue(result.dropRocket());assertFalse(r.request.pending());assertTrue(r.c.owns(r.owner));assertEquals(300,r.c.deadline());
    }
    @Test void anOlderPendingLedgerIsNeverClearedByPostMotorRejection(){
        var r=attachedRig();r.step(0);motor(r,r.owner,-90,0,false);
        r.f.s.self.fireworkBoostLeft=0;r.request.submit(1,32,1,false);r.step(4);long draws=Rng.DRAWS[0];
        var result=motor(r,r.owner,Double.NaN,0,false);assertFalse(result.accepted());assertTrue(result.currentCertified());assertFalse(result.dropRocket());
        assertTrue(r.request.pending());assertEquals(draws,Rng.DRAWS[0]);
    }
    @Test void staleOrChangedOriginRejectsNewCommandsWithoutClaimingTheOldCertificate(){
        var r=clickRig();r.step(0);r.f.s.tick=1;
        var result=motor(r,r.owner,30,10,true);assertFalse(result.accepted());assertTrue(result.holdCurrent());assertFalse(result.currentCertified());
        assertTrue(r.request.pending(),"a stale ticket cannot erase a possibly already executed old native request");
        assertTrue(result.dropRocket());assertTrue(r.c.owns(r.owner));assertEquals(300,r.c.deadline());
    }
    @Test void anArbitrationDeniedFreshRocketIsCancelledEvenWhenTheActualBodyCourseIsClear(){
        var r=clickRig();r.step(0);assertTrue(r.request.pending());
        var reflex=new SkillRun(r.skill,Purpose.ESCAPE,Band.REFLEX,1,0,Situation.ESCAPE);var proposed=new ArrayList<>(r.f.out);
        proposed.add(Intent.of(reflex).put(Channel.MOUSE_R,Button.HOLD));var granted=grants(r,proposed,r.owner,reflex);
        assertTrue(pose(granted));assertFalse(rocket(granted));assertTrue(granted.stream().anyMatch(i->i.owner()==reflex&&i.get(Channel.MOUSE_R)==Button.HOLD));
        var result=motor(r,r.owner,0,r.f.s.self.pitch,false);
        assertTrue(result.accepted());assertTrue(result.dropRocket());assertFalse(r.request.pending());assertEquals(6,result.postSteps());assertEquals(12,result.queries());
    }
    @Test void aForeignUseThatCouldAddAnotherRocketWithdrawsOrbitWithoutSuppressingThatAction(){
        var r=attachedRig();r.step(0);var s=r.f.s;
        var result=r.c.guardOrbitMotor(r.owner,s.tick,true,true,s.self.pos,s.self.vel,s.self.yaw,s.self.pitch,30,0,false);
        assertFalse(result.accepted());assertFalse(result.currentCertified());assertTrue(result.holdCurrent());assertFalse(result.dropRocket());
        assertEquals(FlightContinuation.Mode.SELECT,r.c.mode());assertTrue(r.c.owns(r.owner));assertEquals(300,r.c.deadline());
    }
    @Test void rejectingAnUnexecutedRequestRequiresItsExactSubmissionFrameAndNoConsumption(){
        var request=new FireworkRequest();request.submit(10,32,1,false);long first=request.submission();assertFalse(request.rejectUnexecuted(11,first));assertTrue(request.pending());
        request.observe(11,31,false,false);assertTrue(request.possiblyConsumed());assertFalse(request.rejectUnexecuted(10,first));assertTrue(request.pending());
        request.reset();request.submit(20,32,1,false);long second=request.submission();assertFalse(request.rejectUnexecuted(20,first));assertTrue(request.pending());
        assertTrue(request.rejectUnexecuted(20,second));assertFalse(request.pending());assertFalse(request.rejectUnexecuted(20,second));
        request.submit(20,32,1,false);assertFalse(request.rejectUnexecuted(20,second),"another controller's same-frame submission has a different token");assertTrue(request.pending());
    }
}
