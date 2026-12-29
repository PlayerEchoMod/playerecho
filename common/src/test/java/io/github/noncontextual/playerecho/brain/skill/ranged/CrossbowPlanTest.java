package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.style.ActionEffect;
import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.skill.sustain.Sustain;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CrossbowPlanTest {
    private static Snapshot loaded() {
        var s = new Snapshot();
        s.steeringOnly = s.self.gliding = s.host.volleyReady = true;
        s.self.onGround = false;
        s.self.hp = 6;
        s.self.maxHp = s.self.food = 20;
        s.self.eye = new Vec3(0, .4, 0);
        s.self.pitch = -5;
        s.inv.armedSlots = 1;
        s.inv.bolts[0] = new Snapshot.Bolt(0, false, 0);
        s.inv.hotbarItems[0] = ItemIds.CROSSBOW;
        s.inv.healSelector = ItemIds.HEAL;
        s.inv.slots.put(ItemIds.HEAL, 4);
        s.inv.slots.put(ItemIds.GOLDEN_APPLE, 4);
        s.inv.hotbarItems[4] = ItemIds.GOLDEN_APPLE;
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, 3);
        s.projectileTerrain = (x, y, z) -> false;
        var target = new Snapshot.EnemyView();
        target.pos = new Vec3(0, 0, 30);
        target.eye = new Vec3(0, 1.62, 30);
        target.visible = target.onGround = true;
        target.dist = 30;
        s.targets.add(target);
        return s;
    }

    @Test void theHandCanUseOnlyThePiercingSlotThroughCover() {
        var s = loaded();
        var hand = new CrossbowHold((snap, bolt, flight, input) -> true);
        s.target().raising = true;
        s.target().headYaw = 180;
        s.inv.armedSlots = 3;
        s.inv.bolts[1] = new Snapshot.Bolt(1, false, 0, new ArrowProfile(true, true, 25, 2, 0, 1, 1, 0));
        assertTrue(hand.blocked(s));
        s.host.shots = new ShotLead();
        assertFalse(hand.blocked(s));
        assertEquals(2, hand.slots(s));
        s.target().raising = false;
        assertEquals(3, hand.slots(s));
    }

    @Test void aBoltInFlightLeavesTimeForFoodButDoesNotCountAsAnEarlyHit() {
        var s = loaded();
        var bow = new CrossbowHold((snap, bolt, flight, input) -> fail("preview fired a shot"));
        var meal = new Sustain(null);
        for (boolean free : List.of(false, true)) {
            var book = new ActionBook();
            var c = new SkillContext(s, null, null, null, Rng.seeded(1), 0, new AtomFailMemory(), book);
            var shot = bow.estimate(c, 0);
            double at = bow.impact(s, 0, shot.projectile());
            assertTrue(Double.isFinite(at) && at + HealingFood.remaining(s) > NeedValue.H);
            if (free) bow.registerActions(c);
            else Composition.add(c, bow, Composition.HANDS, v -> true, (ctx, w) ->
                    w.projectile(shot.effect(s, at, bow.cost(s, 0)), false));
            meal.registerActions(c);
            book.seal();
            assertSame(free ? bow : meal, Composition.partner(c, k -> k.handsFeasible(c)));
            if (free) {
                s.tick++;
                s.projectileTerrain = (x, y, z) -> z == 12;
                assertSame(meal, Composition.partner(c, k -> k.handsFeasible(c)));
            }
        }
    }

    @Test void aCrossingRewardsOnlyTheActionWhoseFreeHandMeetsTheShot() {
        var s = loaded();
        s.self.pos = new Vec3(0, 8, 0);
        s.self.eye = new Vec3(0, 8.4, 0);
        s.self.vel = new Vec3(0, .09, .4);
        var t = s.target();
        t.pos = new Vec3(-2.16, 8, 14);
        t.eye = t.pos.add(new Vec3(0, 1.62, 0));
        t.estVel = new Vec3(.22, 0, 0);
        t.dist = t.pos.sub(s.self.pos).length();
        var bow = new CrossbowHold((snap, bolt, flight, input) -> fail("preview fired a shot"));
        var book = new ActionBook();
        var c = new SkillContext(s, null, null, null, Rng.seeded(1), 0, new AtomFailMemory(), book);
        var quick = new Sustain(null);
        var slow = new Sustain(null);
        for (var action : List.of(quick, slow)) {
            int delay = action == quick ? 6 : 12;
            double gain = action == quick ? 1 : 2;
            Composition.add(c, action, Composition.HANDS, v -> true, (ctx, w) ->
                    w.apply(null, new ActionEffect(delay, delay, gain, 0, 0, 0), 0, Composition.HEALTH | Composition.HANDS));
        }
        bow.registerActions(c);
        book.seal();
        var bolt = bow.estimate(c, 0).projectile();
        assertFalse(Double.isFinite(bow.impact(s, 0, bolt)));
        assertTrue(Double.isFinite(bow.impact(s, 6, bolt)));
        assertFalse(Double.isFinite(bow.impact(s, 12, bolt)));
        assertSame(slow, Composition.partner(c, k -> k != bow));
        assertSame(quick, Composition.partner(c, k -> k != bow || k.handsFeasible(c)));
        assertEquals(-1, bow.chosenSlot);

        s.tick++;
        s.projectileTerrain = (x, y, z) -> z == 10;
        assertSame(slow, Composition.partner(c, k -> true));
        s.tick++;
        s.projectileTerrain = (x, y, z) -> false;
        t.allyInCrosshair = true;
        assertSame(slow, Composition.partner(c, k -> true));
        s.tick++;
        t.allyInCrosshair = false;
        s.self.vel = new Vec3(0, -.5, .4);
        s.mace.groundY = 7;
        assertSame(slow, Composition.partner(c, k -> true));
    }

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
