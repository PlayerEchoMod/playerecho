package io.github.noncontextual.playerecho.brain.core;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlightEnvelopeTest {
    private static final Vec3 POS=new Vec3(0,20,0),VEL=new Vec3(.2,-.1,1.3);
    private static final FlightEnvelope.Heading A=new FlightEnvelope.Heading(0,0),B=new FlightEnvelope.Heading(35,-15);
    private static void bodyInside(FlightEnvelope.Bounds bounds,Vec3 point){
        for(double dx:new double[]{-.6,.6})for(double dy:new double[]{0,1.9})for(double dz:new double[]{-.6,.6})
            assertTrue(bounds.contains(point.add(new Vec3(dx,dy,dz))),"the whole swept body must be inside the envelope");
    }
    @Test void everyExpiryAndStartupBranchHasItsWholeNativeSegmentAndBodyInsideTheRightSlice(){
        for(var mode:new FlightEnvelope.Boost[]{FlightEnvelope.Boost.ATTACHED,FlightEnvelope.Boost.STARTING}){
            var forecast=FlightEnvelope.predict(POS,VEL,mode,A,B);assertTrue(forecast.known());assertEquals(mode==FlightEnvelope.Boost.ATTACHED?42:82,forecast.steps());
            for(var heading:new FlightEnvelope.Heading[]{A,B})for(int switchAt=0;switchAt<=6;switchAt++){
                Vec3 at=POS;double[] v={VEL.x(),VEL.y(),VEL.z()};
                for(int tick=0;tick<6;tick++){
                    Ballistics.glideStep(v,heading.yaw(),heading.pitch());var delta=new Vec3(v[0],v[1],v[2]);
                    for(double fraction:new double[]{0,.17,.5,.83,1})bodyInside(forecast.slices().get(tick),at.add(delta.scale(fraction)));
                    at=at.add(delta);
                    if(mode==FlightEnvelope.Boost.ATTACHED?tick<switchAt:tick>=switchAt)
                        Ballistics.fireworkStep(v,Ballistics.direction(heading.yaw(),heading.pitch()));
                }
            }
        }
    }
    @Test void delayedIgnitionThenEarlyRemovalHasEverySweptBodyInsideItsNativeSlice(){
        var prediction=FlightEnvelope.predict(POS,VEL,FlightEnvelope.Boost.STARTING,A,B);
        assertTrue(prediction.known());assertEquals(82,prediction.steps());
        for(var heading:new FlightEnvelope.Heading[]{A,B})for(int start=0;start<=6;start++)for(int stop=start;stop<=6;stop++){
            Vec3 at=POS;double[] v={VEL.x(),VEL.y(),VEL.z()};
            for(int tick=0;tick<6;tick++){
                Ballistics.glideStep(v,heading.yaw(),heading.pitch());var delta=new Vec3(v[0],v[1],v[2]);
                for(double fraction:new double[]{0,.17,.5,.83,1})bodyInside(prediction.slices().get(tick),at.add(delta.scale(fraction)));
                at=at.add(delta);
                if(tick>=start&&tick<stop)Ballistics.fireworkStep(v,Ballistics.direction(heading.yaw(),heading.pitch()));
            }
        }
    }
    @Test void allOriginalPointSamplesAndTheirOldBodyBoxesRemainCoveredWithoutShrinkingObstacles(){
        var prediction=FlightEnvelope.predict(POS,VEL,FlightEnvelope.Boost.ATTACHED,A,B);
        for(var heading:new FlightEnvelope.Heading[]{A,B})for(int boost=0;boost<=6;boost++){
            int[] samples={0};
            var old=NetFlightSafety.forecast(POS,VEL,heading.yaw(),heading.pitch(),boost,point->{
                samples[0]++;
                for(double dx:new double[]{-.6,.6})for(double dy:new double[]{.05,1.9})for(double dz:new double[]{-.6,.6}){
                    var corner=point.add(new Vec3(dx,dy,dz));
                    assertTrue(prediction.slices().stream().anyMatch(bounds->bounds.contains(corner)));
                }
                return NetFlightSafety.Cell.CLEAR;
            });
            assertTrue(old.clear());assertTrue(samples[0]>=6);
        }
    }
    @Test void commonFlightSpeedsFitAWholeDecisionIncludingBothHeadingsAndAStartupProof(){
        for(double speed:new double[]{.35,.5,.65,.8,1,1.3,1.5})for(double vy:new double[]{-.1,0,.2})for(double pitch:new double[]{-15,0,15}){
            var velocity=new Vec3(0,vy,speed);var current=new FlightEnvelope.Heading(0,pitch);var goal=new FlightEnvelope.Heading(20,pitch);
            var body=FlightEnvelope.predict(POS,velocity,FlightEnvelope.Boost.ATTACHED,current,goal);
            var power=FlightEnvelope.predict(POS,velocity,FlightEnvelope.Boost.STARTING,current);
            assertTrue(body.known()&&power.known());assertEquals(83,body.steps()+power.steps());
            var budget=new FlightEnvelope.Budget();int[] calls={0};
            assertTrue(budget.clear(body,bounds->{calls[0]++;return true;}));
            assertTrue(budget.clear(power,bounds->{calls[0]++;return true;}));
            assertEquals(12,calls[0]);assertEquals(12,budget.queries());
            assertTrue(budget.cells()<=FlightEnvelope.Budget.MAX_CELLS);assertTrue(budget.paddedCells()<=FlightEnvelope.Budget.MAX_PADDED_CELLS);
            var pendingBody=FlightEnvelope.predict(POS,velocity,FlightEnvelope.Boost.STARTING,current,goal);
            var pendingBudget=new FlightEnvelope.Budget();assertTrue(pendingBody.known());assertEquals(82,pendingBody.steps());
            assertTrue(pendingBudget.clear(pendingBody,bounds->true));assertEquals(6,pendingBudget.queries());
        }
    }
    @Test void anInteriorThinObstacleDangerOrUnloadedRegionCannotBeSkippedByBranchMerging(){
        var prediction=FlightEnvelope.predict(POS,VEL,FlightEnvelope.Boost.ATTACHED,A,B);
        var slice=prediction.slices().get(3);var obstacle=slice.min().add(slice.max().sub(slice.min()).scale(.5));
        for(String reason:new String[]{"solid thin collision","non-colliding danger","unloaded terrain"}){
            var budget=new FlightEnvelope.Budget();boolean[] visited={false};
            assertFalse(budget.clear(prediction,bounds->{if(bounds.contains(obstacle)){visited[0]=true;return false;}return true;}),reason);
            assertTrue(visited[0]);assertTrue(budget.queries()<=6);
        }
        var narrow=new FlightEnvelope.Budget();
        assertFalse(narrow.clear(prediction,bounds->bounds.min().x()>=-.8&&bounds.max().x()<=.8),"a narrow corridor that cannot contain the entire uncertainty envelope is refused");
    }
    @Test void allProofsShareQueryAndCellBudgetsRatherThanMultiplyingThemPerHeading(){
        var big=new FlightEnvelope.Bounds(new Vec3(0,20,0),new Vec3(2,22,50));
        var prediction=new FlightEnvelope.Prediction(java.util.Collections.nCopies(6,big),0,true);
        var budget=new FlightEnvelope.Budget();assertTrue(budget.clear(prediction,bounds->true));
        assertEquals(2754,budget.cells());assertFalse(budget.clear(prediction,bounds->{fail("cell-budget exhaustion must not read the world");return true;}));assertEquals(6,budget.queries());
        var point=new FlightEnvelope.Bounds(POS,POS);var tiny=new FlightEnvelope.Prediction(java.util.Collections.nCopies(6,point),0,true);
        var queries=new FlightEnvelope.Budget();for(int n=0;n<9;n++)assertTrue(queries.clear(tiny,bounds->true));
        assertEquals(54,queries.queries());assertFalse(queries.clear(tiny,bounds->{fail("query cap must hold across calls");return true;}));
    }
    @Test void invalidOrTooDistantPredictionsFailClosedBeforeAnyWorldRead(){
        var bad=FlightEnvelope.predict(new Vec3(Double.NaN,0,0),VEL,FlightEnvelope.Boost.ATTACHED,A);
        assertFalse(bad.known());
        var far=FlightEnvelope.predict(POS,new Vec3(0,0,20),FlightEnvelope.Boost.NONE,A);assertFalse(far.known());
        var huge=FlightEnvelope.predict(new Vec3(1e308,20,0),VEL,FlightEnvelope.Boost.NONE,A);
        for(var prediction:List.of(bad,far,huge,new FlightEnvelope.Prediction(List.of(),0,true))){
            var budget=new FlightEnvelope.Budget();assertFalse(budget.clear(prediction,bounds->{fail("unknown geometry is not a clear certificate");return true;}));assertEquals(0,budget.queries());
        }
    }
    @Test void stateWorkIsExplicitlyBoundedWithoutMotorOrRngSideEffects(){
        long draws=Rng.DRAWS[0];
        assertEquals(12,FlightEnvelope.predict(POS,VEL,FlightEnvelope.Boost.NONE,A,B).steps());
        assertEquals(42,FlightEnvelope.predict(POS,VEL,FlightEnvelope.Boost.ATTACHED,A,B).steps());
        assertEquals(82,FlightEnvelope.predict(POS,VEL,FlightEnvelope.Boost.STARTING,A,B).steps());
        assertEquals(41,FlightEnvelope.predict(POS,VEL,FlightEnvelope.Boost.STARTING,A).steps());
        assertEquals(draws,Rng.DRAWS[0]);
    }
}
