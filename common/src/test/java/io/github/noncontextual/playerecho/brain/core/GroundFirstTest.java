package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.function.IntSupplier;
import static org.junit.jupiter.api.Assertions.*;

/** AC-GROUND-FIRST-1（design/ground_first.md）：分类、例外与选目标里的位置 */
class GroundFirstTest {
    private static final IntSupplier NONE=()->-1;

    @Test void glidingIsAirAtOnce() {
        assertTrue(GroundFirst.air(true,false,1,0.5,true),"a glider is an air target even low and over ground");
    }
    @Test void aJumpOrAShortKnockUpIsNotAir() {
        assertFalse(GroundFirst.air(false,false,8,1.2,true),"an ordinary jump: low, ground right below");
        assertFalse(GroundFirst.air(false,false,10,6,false),"knocked up high but airborne < 15 frames");
        assertFalse(GroundFirst.air(false,false,40,6,true),"standing ground within 3 blocks below");
        assertFalse(GroundFirst.air(false,false,40,3,false),"not more than 3 blocks above my feet");
        assertFalse(GroundFirst.air(false,true,40,8,false),"on ground (a pillar top) is a ground target");
        assertTrue(GroundFirst.air(false,false,GroundFirst.AIR_TICKS,3.01,false),"hovering high for 15 frames with nothing below");
    }
    @Test void exceptionsRangedReachAndNotInfantry() {
        assertTrue(GroundFirst.restricted(true,true,false,false));
        assertFalse(GroundFirst.restricted(true,true,true,false),"crossbow general may shoot gliders");
        assertFalse(GroundFirst.restricted(true,true,false,true),"a diver within reach is hit");
        assertFalse(GroundFirst.restricted(false,true,false,false),"a flying soldier is not infantry");
        assertFalse(GroundFirst.restricted(true,false,false,false),"ground target");
        assertTrue(GroundFirst.infantry(false,false));
        assertFalse(GroundFirst.infantry(true,false));
        assertFalse(GroundFirst.infantry(false,true),"mace air skill busy");
        assertTrue(GroundFirst.means(false,true),"W4 R2 L6: a lift means is an exception");
        assertTrue(GroundFirst.means(true,false));
        assertFalse(GroundFirst.means(false,false));
    }
    @Test void legacyAttackerClassifierDoesNotDriveTheNewAcquisitionPath() {
        assertFalse(GroundFirst.acceptAttacker(true,true,false),"holding a ground target: do not turn to the air attacker");
        assertTrue(GroundFirst.acceptAttacker(true,false,false),"no target: take it");
        assertTrue(GroundFirst.acceptAttacker(true,true,true),"current target restricted too: take the attacker");
        assertTrue(GroundFirst.acceptAttacker(false,true,false),"ground attacker: unchanged");
    }
    @Test void nearestFirstEvenWhenOfferedLastAndRangeRemainsHard() {
        var scan=new SimpleTargetPolicy.Scan();scan.begin(128*128);
        scan.offer(3,10000);scan.offer(2,144);scan.offer(1,100);
        assertEquals(1,scan.id(0));assertEquals(2,scan.id(1));assertEquals(3,scan.id(2));
        scan.begin(400);scan.offer(4,900);assertEquals(0,scan.size());
    }
    @Test void classifiedAirCannotForceAChangeWhileCurrentCombatIsRetainable() {
        var choice=SimpleTargetPolicy.chooseNearest(NONE,()->12,()->{throw new AssertionError("air acquired over valid current");});
        assertEquals(12,choice.id());assertEquals(SimpleTargetPolicy.Source.RETAINED,choice.source());
    }
}
