package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.function.IntSupplier;
import static org.junit.jupiter.api.Assertions.*;

class SimpleTargetPolicyTest {
    private static final IntSupplier NONE=()->-1;
    private static final IntSupplier UNEXPECTED=()->{throw new AssertionError("unnecessary lower-priority work");};
    @Test void explicitAttackWinsWithoutInspectingCurrentLeaderOrNeighborhood() {
        var choice=SimpleTargetPolicy.choose(()->91,UNEXPECTED,UNEXPECTED,UNEXPECTED);
        assertEquals(91,choice.id());assertEquals(SimpleTargetPolicy.Source.EXPLICIT,choice.source());
    }
    @Test void retainedCombatTargetShortCircuitsAllAcquisitionSources() {
        var choice=SimpleTargetPolicy.choose(NONE,UNEXPECTED,UNEXPECTED,UNEXPECTED,()->7,UNEXPECTED,UNEXPECTED,UNEXPECTED);
        assertEquals(7,choice.id());
        assertEquals(SimpleTargetPolicy.Source.RETAINED,choice.source());
    }
    @Test void explicitAndRetainedSkipTheCombinedAcquisitionCallback() {
        java.util.function.Supplier<SimpleTargetPolicy.Choice> unexpected=()->{throw new AssertionError("acquisition ran");};
        assertEquals(new SimpleTargetPolicy.Choice(91,SimpleTargetPolicy.Source.EXPLICIT),SimpleTargetPolicy.chooseNearest(()->91,UNEXPECTED,unexpected));
        assertEquals(new SimpleTargetPolicy.Choice(7,SimpleTargetPolicy.Source.RETAINED),SimpleTargetPolicy.chooseNearest(NONE,()->7,unexpected));
    }
    @Test void nearestCandidateIgnoresEventLeaderAndCalloutSourceOrder() {
        for(var source:SimpleTargetPolicy.Source.values()) {
            var c=new SimpleTargetPolicy.Candidates();
            c.offer(50,900,SimpleTargetPolicy.Source.LEADER);c.offer(40,400,SimpleTargetPolicy.Source.HIT_BY);
            c.offer(30,100,SimpleTargetPolicy.Source.CALLOUT);c.offer(2,4,source);
            assertEquals(2,c.get(0).id());assertEquals(source,c.get(0).source());
        }
        var ties=new SimpleTargetPolicy.Candidates();ties.offer(8,4,SimpleTargetPolicy.Source.HIT_BY);ties.offer(3,4,SimpleTargetPolicy.Source.NEAREST);
        assertEquals(3,ties.get(0).id());ties.offer(3,4,SimpleTargetPolicy.Source.LEADER);assertEquals(2,ties.size());
        ties.offer(-1,1,SimpleTargetPolicy.Source.LEADER);ties.offer(7,Double.NaN,SimpleTargetPolicy.Source.LEADER);assertEquals(2,ties.size());
    }
    @Test void validCurrentNeverRunsAcquisitionAndInvalidCurrentUsesTheDistanceWinner() {
        var policy=new SimpleTargetPolicy(80);
        selectNearest(policy,0,NONE,i->false,()->new SimpleTargetPolicy.Choice(7,SimpleTargetPolicy.Source.HIT_BY));
        for(int tick=1;tick<=400;tick++)assertEquals(7,selectNearest(policy,tick,NONE,i->i==7,()->{throw new AssertionError("valid target reconsidered");}));
        assertEquals(SimpleTargetPolicy.Source.RETAINED,policy.source());
        assertEquals(2,selectNearest(policy,401,NONE,i->false,()->new SimpleTargetPolicy.Choice(2,SimpleTargetPolicy.Source.NEAREST)));
        assertEquals(SimpleTargetPolicy.Source.NEAREST,policy.lastAcquiredSource());assertEquals(401,policy.lastAcquiredTick());
    }
    @Test void restrictedAirGraceHasExactBoundaryAndResetsOnRecoveryOrIdentityChange() {
        var hold=new SimpleTargetPolicy.AirHold();
        assertTrue(hold.retain(5,20,true));assertTrue(hold.retain(5,119,true));assertFalse(hold.retain(5,120,true));
        assertTrue(hold.retain(5,121,false));assertTrue(hold.retain(5,122,true));assertTrue(hold.retain(5,221,true));assertFalse(hold.retain(5,222,true));
        assertTrue(hold.retain(6,223,true));assertTrue(hold.retain(6,322,true));assertFalse(hold.retain(6,323,true));
        assertFalse(hold.retain(-1,324,true));assertTrue(hold.retain(6,325,true));
    }
    private static int holdCurrent(SimpleTargetPolicy policy,long tick,boolean valid,boolean restricted) {
        boolean retain=policy.airHold.retain(valid?policy.current():-1,tick,restricted);
        return selectNearest(policy,tick,NONE,id->retain,()->new SimpleTargetPolicy.Choice(-1,SimpleTargetPolicy.Source.NONE));
    }
    private static void acquire(SimpleTargetPolicy policy,long tick,int id) {
        selectNearest(policy,tick,NONE,i->false,()->new SimpleTargetPolicy.Choice(id,SimpleTargetPolicy.Source.NEAREST));
    }
    @Test void actualPolicyKeepsRestrictedCurrentFor99TicksThenDropsAt100() {
        var p=new SimpleTargetPolicy(80);acquire(p,0,7);
        assertEquals(7,holdCurrent(p,20,true,true));assertEquals(7,holdCurrent(p,119,true,true));
        assertEquals(-1,holdCurrent(p,120,true,true));
        acquire(p,121,7); // Same entity identity must start a fresh episode after a drop.
        assertEquals(7,holdCurrent(p,122,true,true));assertEquals(7,holdCurrent(p,221,true,true));assertEquals(-1,holdCurrent(p,222,true,true));
    }
    @Test void actualPolicyResetsGraceForRecoveryInvalidityExplicitHuntAndSameIdReacquisition() {
        var p=new SimpleTargetPolicy(80);acquire(p,0,7);
        assertEquals(7,holdCurrent(p,10,true,true));assertEquals(7,holdCurrent(p,109,true,true));
        assertEquals(7,holdCurrent(p,110,true,false));assertEquals(7,holdCurrent(p,111,true,true));
        assertEquals(7,holdCurrent(p,210,true,true));
        assertEquals(-1,holdCurrent(p,211,false,true),"invalid/dead targets get no grace");
        acquire(p,212,7);assertEquals(7,holdCurrent(p,213,true,true));
        assertEquals(7,selectNearest(p,312,()->7,i->{throw new AssertionError("explicit consulted retain");},()->{throw new AssertionError("explicit acquired");}));
        assertEquals(7,holdCurrent(p,313,true,true));assertEquals(7,holdCurrent(p,412,true,true));
        // Even without a gap or identity change, acquisition is a new episode, not retained combat.
        acquire(p,413,7);assertEquals(7,holdCurrent(p,414,true,true));assertEquals(7,holdCurrent(p,513,true,true));
        p.relocated();acquire(p,514,9);assertEquals(9,holdCurrent(p,515,true,true));assertEquals(-1,holdCurrent(p,615,true,true));
    }
    @Test void unreachableExclusionExpiresAndRelocationCannotCarryAnOldEntityIdentity() {
        var policy=new SimpleTargetPolicy(80);
        selectNearest(policy,10,NONE,i->false,()->new SimpleTargetPolicy.Choice(7,SimpleTargetPolicy.Source.NEAREST));policy.rejectCurrent(20);
        assertTrue(policy.marked(7,99));assertFalse(policy.marked(7,100));
        policy.relocated();assertEquals(-1,policy.current());assertFalse(policy.marked(7,21));
        assertEquals(-1,selectNearest(policy,22,NONE,i->true,()->new SimpleTargetPolicy.Choice(-1,SimpleTargetPolicy.Source.NONE)));
    }
    @Test void scanKeepsTheNearestFourInStableDistanceThenIdentityOrderWithoutSortingAllCandidates() {
        var scan=new SimpleTargetPolicy.Scan();scan.begin(100);
        for(int id:new int[]{8,6,4,2,9,7,5,3,1})scan.offer(id,id==1?4:id*id);
        assertEquals(4,scan.size());
        assertEquals(1,scan.id(0));assertEquals(2,scan.id(1));assertEquals(3,scan.id(2));assertEquals(4,scan.id(3));
        scan.offer(1,4);assertEquals(4,scan.size());
        scan.offer(0,Double.NaN);scan.offer(0,-1);scan.offer(0,101);assertEquals(1,scan.id(0));
    }
    @Test void fourPermanentlyBlockedNearestTargetsCannotStarveTheFifthVisibleTarget() {
        var policy=new SimpleTargetPolicy(80);var scan=policy.scan(16);int casts=0,chosen=-1;
        for(int round=0;round<2;round++) {
            scan.begin(256);for(int id=9;id>=1;id--)scan.offer(id,id*id);
            int scanCasts=0;
            for(int i=0;i<scan.size();i++) {
                int id=scan.id(i);casts++;scanCasts++;scan.examined(i);
                if(id==5){chosen=id;break;}
            }
            assertTrue(scanCasts<=4);
        }
        assertEquals(5,chosen);assertEquals(5,casts,"continuation reaches fifth rather than retrying four blocked candidates");
    }
    @Test void recedingEnemyDoesNotHideANearbyAttackerAfterTurning() {
        var scan=new SimpleTargetPolicy.Scan();
        scan.begin(256);scan.offer(5,4);scan.offer(4,25);
        scan.examined(0);scan.examined(1);
        scan.begin(256);scan.offer(4,36);scan.offer(5,3);
        assertEquals(5,scan.id(0));
    }
    @Test void unavailableRayBudgetDoesNotAdvancePastAnUnexaminedCandidateAndShortTailWraps() {
        var scan=new SimpleTargetPolicy.Scan();scan.begin(100);
        for(int id=1;id<=5;id++)scan.offer(id,id*id);
        scan.examined(0);scan.examined(1); // Other work spent the remaining rays; entries3/4 were never examined.
        scan.begin(100);for(int id=1;id<=5;id++)scan.offer(id,id*id);
        assertEquals(3,scan.id(0));assertEquals(5,scan.id(2));scan.examined(2);
        scan.begin(100);for(int id=1;id<=5;id++)scan.offer(id,id*id);
        assertEquals(1,scan.id(0));
        scan.reset();
        scan.begin(100);for(int id=5;id>=1;id--)scan.offer(id,id*id);
        assertEquals(1,scan.id(0));
    }
    @Test void nearAndFarContinuationAreIndependentAndNearbyAndDistantAcquisitionAreStaggered() {
        var policy=new SimpleTargetPolicy(80);var near=policy.scan(16);var far=policy.scan(144);
        near.begin(256);near.offer(1,1);near.examined(0);
        far.begin(20736);far.offer(1,1);assertEquals(1,far.id(0));
        int nearby=0,full=0;
        for(int tick=0;tick<20;tick++) {
            double radius=SimpleTargetPolicy.scanRadius(tick,3,144);
            if(radius==16)nearby++;if(radius==144)full++;
        }
        assertEquals(4,nearby);assertEquals(1,full);
        for(int tick=0;tick<20;tick++)assertEquals(SimpleTargetPolicy.scanRadius(tick,3,144),SimpleTargetPolicy.scanRadius(tick+20,3,144));
        assertEquals(0,SimpleTargetPolicy.scanRadius(0,0,Double.NaN));
        assertEquals(8,SimpleTargetPolicy.scanRadius(0,0,8));
    }

    static int selectNearest(SimpleTargetPolicy policy,long tick,java.util.function.IntSupplier explicit,java.util.function.IntPredicate retained,java.util.function.Supplier<SimpleTargetPolicy.Choice> acquisition) {
        int current=policy.current();
        return policy.commit(tick,SimpleTargetPolicy.chooseNearest(explicit,()->current>=0&&retained.test(current)?current:-1,acquisition),null);
    }
}
