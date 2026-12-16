package io.github.noncontextual.playerecho.brain.core;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GreetingTargetTest {
    private static GreetingTarget.Candidate candidate(int id,double x,double z){return new GreetingTarget.Candidate(id,"w","null",new Vec3(x,0,z),true,true);}
    private static int select(GreetingTarget.Candidate... candidates){return GreetingTarget.nearest("w","null",Vec3.ZERO,new Vec3(0,0,1),List.of(candidates));}

    @Test void choosesOnlyTheNearestFacedVisibleArmyBotWithStableTies(){
        assertEquals(2,select(candidate(8,0,2.8),candidate(2,0,2),candidate(4,0,2)));
        assertEquals(2,select(candidate(4,0,2),candidate(8,0,2.8),candidate(2,0,2)));
        assertEquals(-1,select(candidate(1,0,-2)));
        assertEquals(-1,select(candidate(1,2,0)));
        assertEquals(1,select(candidate(1,Math.sin(Math.toRadians(25))*2,Math.cos(Math.toRadians(25))*2)));
        assertEquals(-1,select(candidate(1,Math.sin(Math.toRadians(35))*2,Math.cos(Math.toRadians(35))*2)));
    }

    @Test void rangeWorldFactionAndBotEligibilityAreAllRequired(){
        assertEquals(1,select(candidate(1,0,1)));assertEquals(1,select(candidate(1,0,3)));
        assertEquals(-1,select(candidate(1,0,.99)));assertEquals(-1,select(candidate(1,0,3.01)));
        for(var rejected:List.of(new GreetingTarget.Candidate(1,"other","null",new Vec3(0,0,2),true,true),
                new GreetingTarget.Candidate(1,"w","other",new Vec3(0,0,2),true,true),
                new GreetingTarget.Candidate(1,"w","null",new Vec3(0,0,2),false,true),
                new GreetingTarget.Candidate(1,"w","null",new Vec3(0,0,2),true,false)))assertEquals(-1,select(rejected));
    }

    @Test void aFullGestureEmitsOnlyOneTargetedReleaseEvent(){
        var observer=new GreetingTarget.Observer();observer.observe(0,7,false);observer.observe(1,7,true);
        assertEquals(-1,observer.event().target());
        var event=observer.observe(2,7,false);assertEquals(7,event.target());assertEquals(2,event.at());assertEquals(1,event.sequence());
        assertEquals(event,observer.observe(2,8,true),"multiple observers in one tick cannot duplicate the event");
        for(int tick=3;tick<20;tick++)assertEquals(1,observer.observe(tick,7,false).sequence());
    }

    @Test void aLongHoldAndAnInitiallyHeldKeyNeverMirrorIntoRepeatedResponses(){
        var observer=new GreetingTarget.Observer();observer.observe(0,7,false);
        for(int tick=1;tick<=100;tick++)assertEquals(0,observer.observe(tick,7,true).sequence());
        assertEquals(1,observer.observe(101,7,false).sequence());
        var initiallyDown=new GreetingTarget.Observer();initiallyDown.observe(0,7,true);
        assertEquals(0,initiallyDown.observe(1,7,false).sequence(),"seeing only an existing hold is not a full gesture");
        initiallyDown.observe(2,7,true);assertEquals(1,initiallyDown.observe(3,7,false).sequence());
    }

    @Test void turningChangingTheNearestTargetOrLosingObservationCancelsTheGesture(){
        for(int replacement:new int[]{-1,8}){
            var observer=new GreetingTarget.Observer();observer.observe(0,7,false);observer.observe(1,7,true);
            observer.observe(2,replacement,true);assertEquals(0,observer.observe(3,7,false).sequence());
        }
        var lost=new GreetingTarget.Observer();lost.observe(0,7,false);lost.observe(1,7,true);
        assertEquals(0,lost.observe(20,7,false).sequence());
        lost.observe(21,7,true);assertEquals(1,lost.observe(22,7,false).sequence());
        assertEquals(-1,lost.observe(0,7,false).target(),"clock rollback discards an old world's observation");
    }

    @Test void quietStandingDoesNotScanButACompleteLateReplyRetainsItsSafetyWindow(){
        var none=new GreetingTarget.Event(0,Long.MIN_VALUE,-1);
        assertFalse(GreetingTarget.needsObservation(100,false,false,none));
        assertTrue(GreetingTarget.needsObservation(100,true,false,none),"a new down must choose its actual target");
        assertTrue(GreetingTarget.needsObservation(100,false,true,none),"the release edge must validate the same nearest target");
        var released=new GreetingTarget.Event(1,100,7);
        for(int tick=100;tick<=127;tick++)assertTrue(GreetingTarget.needsObservation(tick,false,false,released),"keep target safety beyond the eight-tick event delivery window");
        assertFalse(GreetingTarget.needsObservation(128,false,false,released));
        assertFalse(GreetingTarget.needsObservation(99,false,false,released),"an old clock's future event is not an active response");
    }
}
