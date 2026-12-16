package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CrossbowPlanTest {
    private static CrossbowPlan plan(boolean charged,boolean loading,boolean loadable,boolean ammo,
                                      boolean visible,double distance,int cooldown,int hold) {
        return CrossbowPlan.choose(charged,loading,loadable,ammo,visible,distance,24,cooldown,hold);
    }

    @Test void chargedCrossbowIsStowedThroughoutClosedWindowsThenSelectedWithoutAnotherWait() {
        assertEquals(CrossbowPlan.MELEE,plan(true,false,true,false,false,12,0,0));
        assertEquals(CrossbowPlan.MELEE,plan(true,false,true,false,true,25,0,0));
        for(int cooldown=30;cooldown>0;cooldown--)
            assertEquals(CrossbowPlan.MELEE,plan(true,false,true,false,true,12,cooldown,0));
        for(int hold=12;hold>0;hold--)
            assertEquals(CrossbowPlan.MELEE,plan(true,false,true,false,true,12,0,hold));
        assertEquals(CrossbowPlan.SHOT,plan(true,false,false,true,true,24,0,0),
                "a real loaded projectile is ready at the existing window; preparing the next ammo must not delay it");
    }

    @Test void hotbarRocketsNeedAnOffhandPreparationGapBeforeDrawingEvenIfArrowsAreAvailable() {
        assertEquals(CrossbowPlan.AMMO,plan(false,false,false,true,true,12,0,0));
        assertEquals(CrossbowPlan.AMMO,plan(false,false,true,true,true,12,0,0));
        assertEquals(CrossbowPlan.RELOAD,plan(false,false,true,false,true,12,0,0));
        assertEquals(CrossbowPlan.MELEE,plan(false,false,false,false,true,12,0,0));
    }

    @Test void aStartedRealDrawContinuesThroughCooldownAndAmmoObservationChanges() {
        for(int tick=0;tick<30;tick++)
            assertEquals(CrossbowPlan.RELOAD,plan(false,true,false,true,false,30,30-tick,10));
        assertEquals(CrossbowPlan.MELEE,plan(true,false,false,false,false,30,0,0),
                "after native charging finishes the bow can be put away while closing distance");
    }

    @Test void aRefusalSteersFromTheFirstHoldTickThroughTheLast() {
        var clear = CrossbowPlan.Shield.CLEAR;
        for (int remaining = 20; remaining > 0; remaining--) {
            assertTrue(CrossbowPlan.changeAngle(true, true, 14, 24, remaining, clear));
            assertFalse(CrossbowPlan.changeAngle(false, true, 14, 24, remaining, clear));
        }
        assertFalse(CrossbowPlan.changeAngle(true, true, 14, 24, 0, clear));
        assertFalse(CrossbowPlan.changeAngle(true, false, 14, 24, 20, clear));
        assertFalse(CrossbowPlan.changeAngle(true, true, 25, 24, 20, clear));
        assertFalse(CrossbowPlan.changeAngle(true, true, 14, 24, 20, CrossbowPlan.Shield.AWAY));
    }

    /** 0.9.3 F1：对着举起的盾——没上弦不开始上弦、已上弦拿住时站住不发、拿满改近战（保持上弦）；已开始的上弦照做完 */
    @Test void raisedShieldFacingMeHoldsOrStowsTheCrossbow() {
        CrossbowPlan.Shield clear=CrossbowPlan.Shield.CLEAR,hold=CrossbowPlan.Shield.HOLD,away=CrossbowPlan.Shield.AWAY;
        assertEquals(CrossbowPlan.SHOT,CrossbowPlan.choose(true,false,true,false,true,12,24,0,0,clear));
        assertEquals(CrossbowPlan.SHOT,CrossbowPlan.choose(true,false,true,false,true,12,24,0,0,hold),"held: stand and aim, the caller does not press fire");
        assertEquals(CrossbowPlan.MELEE,CrossbowPlan.choose(true,false,true,false,true,12,24,0,0,away),"hold expired: melee, the crossbow stays charged");
        assertEquals(CrossbowPlan.MELEE,CrossbowPlan.choose(false,false,true,false,true,12,24,0,0,away),"not loaded: do not start loading into the shield");
        assertEquals(CrossbowPlan.RELOAD,CrossbowPlan.choose(false,true,true,false,true,12,24,0,0,away),"a started load finishes");
        assertEquals(CrossbowPlan.RELOAD,CrossbowPlan.choose(false,false,true,false,true,12,24,0,0,clear));
    }

    private static IntentOwner owner(Band band,int order) {
        return new IntentOwner() {
            public Band band(){return band;}public int regOrder(){return order;}public void denied(Intent i){}
        };
    }

    @Test void omittingMainWeaponSelectionLetsTheExistingNormalizerCompleteSelectThenF() {
        var arb=new Arbiter();var main=owner(Band.MAIN,0);var base=owner(Band.BASELINE,1);
        arb.hotbar(0,v->v instanceof HotbarSlot h?h.slot():"F".equals(v)?Arbiter.HOTBAR_F:-1);
        var draw=Intent.of(main).put(Channel.HOTBAR,new HotbarSlot(1));
        var ammo=Intent.of(base).put(Channel.HOTBAR,new HotbarSlot(5));
        arb.resolve(0,List.of(draw,ammo),List.of());assertEquals(new HotbarSlot(1),arb.get(Channel.HOTBAR));
        arb.hotbar(1,v->v instanceof HotbarSlot h?h.slot():"F".equals(v)?Arbiter.HOTBAR_F:-1);
        arb.resolve(1,List.of(ammo),List.of());assertEquals(new HotbarSlot(5),arb.get(Channel.HOTBAR));
        var swap=Intent.of(base).put(Channel.HOTBAR,"F");
        arb.hotbar(5,v->v instanceof HotbarSlot h?h.slot():"F".equals(v)?Arbiter.HOTBAR_F:-1);
        arb.resolve(2,List.of(swap),List.of());assertEquals("F",arb.get(Channel.HOTBAR));
    }

    @Test void targetlessPreloadRetainsRightButtonButExplicitReleaseStillWins() {
        var s=new Snapshot();s.self.usingItem=true;s.self.activeItem="minecraft:crossbow";
        var skill=new CrossbowHold();var run=new SkillRun(skill,null,Band.BASELINE,1,0,null);
        var out=new ArrayList<Intent>();skill.tick(run,new SkillContext(s,null,null,null,null,Rng.seeded(71)),out::add);
        assertEquals(1,out.size());assertEquals(Button.HOLD,out.get(0).get(Channel.MOUSE_R));
        var release=Intent.of(owner(Band.MAIN,0)).put(Channel.MOUSE_R,Button.RELEASE);out.add(release);
        var arb=new Arbiter();arb.resolve(0,out,List.of(),true);
        assertEquals(Button.RELEASE,arb.get(Channel.MOUSE_R),"lost-target/travel and completed-pull releases retain authority");
    }
}
