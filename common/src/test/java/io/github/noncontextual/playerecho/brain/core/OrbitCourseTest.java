package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OrbitCourseTest {
    private static final Vec3 ANCHOR=new Vec3(0,90,0);
    private static OrbitCourse.Course course(Vec3 position,Vec3 velocity,int direction,double gap,double lag){
        return OrbitCourse.course(position,velocity,ANCHOR,94,direction,.05,gap,lag,100,0);
    }
    private static void finite(OrbitCourse.Course c){
        assertTrue(Double.isFinite(c.look().x()));assertTrue(Double.isFinite(c.look().y()));assertTrue(Double.isFinite(c.look().z()));
        assertTrue(Double.isFinite(c.yaw()));assertTrue(Double.isFinite(c.pitch()));assertTrue(Double.isFinite(c.radius()));
    }
    @Test void outsideTurnsInwardAndInsideTurnsOutwardInsteadOfOnlyRotatingYaw(){
        var velocity=new Vec3(0,0,1);
        var outside=course(new Vec3(40,94,0),velocity,1,1,0);
        var inside=course(new Vec3(10,94,0),velocity,1,1,0);
        assertTrue(outside.feasible());assertTrue(inside.feasible());
        assertTrue(outside.look().x()<40);assertTrue(inside.look().x()>10);
        assertTrue(outside.look().z()>0);assertTrue(inside.look().z()>0);
    }
    @Test void idealConstantSpeedSamplesConvergeFromBothSidesWithSeveralDecisionGaps(){
        // Kinematic vector-field check only: this is not elytra physics or a collision/energy proof.
        for(int gap:new int[]{1,4,8})for(double initial:new double[]{10,40}){
            Vec3 p=new Vec3(initial,94,0),v=new Vec3(0,0,1);double radius=0;
            for(int i=0;i<400;i++){
                var c=course(p,v,1,gap,0);assertTrue(c.feasible());radius=c.radius();
                double dx=c.look().x()-p.x(),dz=c.look().z()-p.z(),length=Math.hypot(dx,dz);
                v=new Vec3(dx/length,0,dz/length);p=p.add(v.scale(gap));
            }
            assertTrue(Math.abs(Math.hypot(p.x(),p.z())-radius)<1.2,"gap="+gap+" initial="+initial);
        }
    }
    @Test void theCenterAndPredictionCenterHaveFiniteDeterministicMomentumBasedFallbacks(){
        var velocity=new Vec3(0,0,1);
        for(int direction:new int[]{-1,1}){
            var center=course(new Vec3(0,94,0),velocity,direction,1,0);
            assertTrue(center.feasible());finite(center);
            assertEquals(center,course(new Vec3(0,94,0),velocity,direction,1,0));
            // Position plus half-sample prediction is exactly the center here.
            var predictedCenter=course(new Vec3(0,94,-.5),velocity,direction,1,0);
            assertTrue(predictedCenter.feasible());finite(predictedCenter);assertTrue(predictedCenter.look().z()>-.5);
        }
    }
    @Test void cruiseHeightAndCenterBelongToTheEpisodeInsteadOfFollowingCurrentAltitude(){
        var first=course(new Vec3(20,90,0),new Vec3(0,0,1),1,1,0);
        var high=course(new Vec3(20,98,0),new Vec3(0,0,1),1,1,0);
        assertEquals(94,first.look().y());assertEquals(94,high.look().y());
        assertTrue(first.pitch()<0);assertTrue(high.pitch()>0);
        assertEquals(first.look().x(),high.look().x());assertEquals(first.look().z(),high.look().z());
        assertEquals(90,ANCHOR.y());
    }
    @Test void directionAndMinecraftYawSignsAreExplicitAndStable(){
        var pos=new Vec3(20,94,0);
        var positive=course(pos,new Vec3(0,0,1),1,1,0);
        var negative=course(pos,new Vec3(0,0,-1),-1,1,0);
        assertTrue(positive.look().z()>0);assertTrue(negative.look().z()<0);
        assertTrue(positive.yaw()>0&&positive.yaw()<90);
        assertTrue(negative.yaw()>90&&negative.yaw()<180);
        assertEquals(positive.yaw(),course(pos,new Vec3(0,0,1),1,1,0).yaw());
    }
    @Test void decisionGapAndTurnLagAreNativeTicksAndAdvanceTheHeadingWithoutChangingTheAnchor(){
        var p=new Vec3(20,94,0);var v=new Vec3(0,0,1);
        var one=course(p,v,1,1,0);var eight=course(p,v,1,8,0);var delayed=course(p,v,1,1,6);
        assertTrue(eight.radius()>=one.radius());assertEquals(one.radius(),delayed.radius(),1e-10);
        assertTrue(eight.yaw()>one.yaw());assertTrue(delayed.yaw()>eight.yaw());
        // A huge update gap cannot be smuggled into an orbit that cannot accommodate its preview.
        var impossible=OrbitCourse.course(p,v,ANCHOR,94,1,.05,80,0,30,0);
        assertFalse(impossible.feasible());finite(impossible);
    }
    @Test void heldInputChordUsesTheActualDecisionGapAndMayNotFitAnOtherwisePermittedRadius(){
        var p=new Vec3(20,94,0);var v=new Vec3(0,0,1);
        double previous=0;
        for(int gap:new int[]{1,4,8}){
            var c=course(p,v,1,gap,0);assertTrue(c.feasible());
            assertEquals(gap/(2*Math.sin(Math.min(Math.PI,.05*gap)*.5)),c.radius(),1e-10);
            assertTrue(c.radius()>=previous);previous=c.radius();
        }
        var one=OrbitCourse.course(p,v,ANCHOR,94,1,.05,1,0,20.05,0);
        var eight=OrbitCourse.course(p,v,ANCHOR,94,1,.05,8,0,20.05,0);
        assertTrue(one.feasible());assertFalse(eight.feasible());finite(eight);
        var cappedTurn=OrbitCourse.course(p,v,ANCHOR,94,1,1,8,0,100,0);
        assertTrue(cappedTurn.feasible());assertEquals(4,cappedTurn.radius(),1e-10);
    }
    @Test void actualSpeedTurningAbilityAndStablePersonalPreferenceDetermineTheRadius(){
        var p=new Vec3(20,94,0);var v=new Vec3(0,0,1);
        var slow=course(p,v,1,1,0);var fast=course(p,v.scale(2),1,1,0);
        assertEquals(slow.radius()*2,fast.radius(),1e-9);
        var weakerTurn=OrbitCourse.course(p,v,ANCHOR,94,1,.025,1,0,100,0);
        assertTrue(weakerTurn.radius()>slow.radius());
        var inner=OrbitCourse.course(p,v,ANCHOR,94,1,.05,1,0,100,.2);
        var outer=OrbitCourse.course(p,v,ANCHOR,94,1,.05,1,0,100,.8);
        assertTrue(inner.radius()<outer.radius());assertTrue(outer.radius()<=100);
        var insufficient=OrbitCourse.course(p,v,ANCHOR,94,1,.05,1,0,10,.5);
        assertFalse(insufficient.feasible());finite(insufficient);
    }
    @Test void stationaryVelocityDoesNotClaimHoverOrAnUnpoweredPerpetualOrbit(){
        var c=course(new Vec3(20,94,0),Vec3.ZERO,1,1,0);
        assertFalse(c.feasible());finite(c);
    }
    @Test void nonfiniteOrInvalidInputsReturnFiniteExplicitlyInfeasibleDiagnostics(){
        var p=new Vec3(20,94,0);var v=new Vec3(0,0,1);
        for(double bad:new double[]{Double.NaN,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY}){
            var results=new OrbitCourse.Course[]{
                course(new Vec3(bad,94,0),v,1,1,0),course(p,new Vec3(0,bad,1),1,1,0),
                OrbitCourse.course(p,v,new Vec3(0,90,bad),94,1,.05,1,0,100,0),
                OrbitCourse.course(p,v,ANCHOR,bad,1,.05,1,0,100,0),
                OrbitCourse.course(p,v,ANCHOR,94,1,bad,1,0,100,0),course(p,v,1,bad,0),course(p,v,1,1,bad),
                OrbitCourse.course(p,v,ANCHOR,94,1,.05,1,0,bad,0),OrbitCourse.course(p,v,ANCHOR,94,1,.05,1,0,100,bad)
            };
            for(var c:results){assertFalse(c.feasible());finite(c);}
        }
        for(var c:new OrbitCourse.Course[]{course(null,v,1,1,0),course(p,null,1,1,0),course(p,v,0,1,0),course(p,v,1,0,0),
                course(p,v,1,1,-1),OrbitCourse.course(p,v,ANCHOR,94,1,0,1,0,100,0),
                OrbitCourse.course(p,v,ANCHOR,94,1,.05,1,0,0,0),OrbitCourse.course(p,v,ANCHOR,94,1,.05,1,0,100,1.1)}){
            assertFalse(c.feasible());finite(c);
        }
    }
    @Test void finiteButOverflowingArithmeticCannotLeakNanOrInfiniteLookAngles(){
        var huge=new Vec3(Double.MAX_VALUE,94,Double.MAX_VALUE);
        var c=OrbitCourse.course(huge,new Vec3(1,0,1),new Vec3(-Double.MAX_VALUE,90,0),94,1,.05,1,0,100,0);
        assertFalse(c.feasible());finite(c);
        var tinyTurn=OrbitCourse.course(new Vec3(20,94,0),new Vec3(1,0,1),ANCHOR,94,1,Double.MIN_VALUE,1,0,100,0);
        assertFalse(tinyTurn.feasible());finite(tinyTurn);
    }
}
