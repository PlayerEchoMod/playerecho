package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TotemDemandTest {
    private static HabitView habit(double line) {
        return new HabitView(){public double num(String key,double fallback){return key.equals("offhand.totemAt")?line:fallback;}public String str(String key,String fallback){return fallback;}};
    }
    private static Snapshot swords(int n) {
        var s = new Snapshot();
        s.self.hp = s.self.maxHp = 20;
        s.self.armor = 20;
        s.inv.slots.put(ItemIds.TOTEM, 3);
        for (int i = 0; i < n; i++) {
            var e = new Snapshot.EnemyView();
            e.id = i + 1;
            e.visible = true;
            e.dist = 2;
            e.facingDot = 1;
            e.mainHandClass = "sword";
            s.targets.add(e);
        }
        return s;
    }

    @Test void theSameHealthNeedsATotemOnlyWhenThisFightCanKill() {
        assertFalse(TotemDemand.wants(swords(1), 0, 1, habit(9)), "one sword does not empty a full bar in the window");
        assertTrue(TotemDemand.wants(swords(4), 0, 1, habit(9)), "four of them do");
        var remembered = swords(0);
        remembered.self.maxHit = 4;
        assertFalse(TotemDemand.wants(remembered, 0, 1, habit(9)));
        remembered.self.maxHit = 18;
        assertTrue(TotemDemand.wants(remembered, 0, 1, habit(9)), "the same blow again from someone out of sight");
    }

    @Test void aWeakSmashOnItsWayDoesNotHideTheSwords() {
        var s = swords(4);
        s.smashDue = s.tick + 1;
        s.smashDamage = 3;
        assertTrue(TotemDemand.wants(s, 0, 4, habit(9)));
    }

    @Test void aLateSwapperOnlyAsksForALittleMore() {
        var s = swords(0);
        s.self.maxHit = 4;
        s.self.hp = 8;
        assertTrue(TotemDemand.wants(s, 0, 1, habit(9)));
        assertFalse(TotemDemand.wants(s, 0, 1, habit(5)));
        s.self.hp = 5;
        assertTrue(TotemDemand.wants(s, 0, 1, habit(5)));
    }

    @Test void anAlmostFinishedAppleIsNotThrownAway() {
        var s = swords(1);
        s.self.armor = 0;
        s.self.hp = 12;
        s.self.activeConsumable = s.self.usingItem = true;
        s.self.activeItem = ItemIds.GOLDEN_APPLE;
        s.inv.healSelector = ItemIds.HEAL;
        s.inv.slots.put(ItemIds.HEAL, 0);
        s.inv.slots.put(ItemIds.GOLDEN_APPLE, 0);
        s.self.useLeft = 4;
        assertFalse(TotemDemand.wants(s, 0, 1, habit(9)));
        s.self.maxHit = 14;
        assertFalse(TotemDemand.wants(s, 0, 1, habit(9)), "a remembered blow is as unlikely in these four ticks");
        s.self.maxHit = 0;
        s.self.useLeft = 30;
        assertTrue(TotemDemand.wants(s, 0, 1, habit(9)));
    }

    @Test void aCoveredSmashCanLeaveTheOffhandAloneBelowTheUsualLine() {
        var s = new Snapshot();
        s.tick = 30;
        s.self.hp = 5;
        s.inv.offhand = ItemIds.SHIELD;
        s.inv.slots.put(ItemIds.TOTEM, 2);
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.SHIELD;
        s.self.useTicks = 9;
        s.smashDue = 34;
        s.smashDamage = 19;
        s.smashCovered = 1;
        var skill = new TotemSwap(new OffhandSwap(new Dist.Fixed(0)));
        var run = new SkillRun(skill, null, Band.REFLEX, 0, 0, null);
        var c = new SkillContext(s, null, null, habit(9), null, Rng.of(new java.util.Random(8)));
        var out = new ArrayList<Intent>();
        skill.tick(run, c, out::add);
        assertTrue(out.isEmpty());
        s.tick++;
        s.smashCovered = 0;
        skill.tick(run, c, out::add);
        assertEquals(1, out.size());
        assertTrue(out.getFirst().urgentHand);
        assertEquals(ItemIds.TOTEM, out.getFirst().get(Channel.HOTBAR));
    }

    @Test void aSecondTotemAlreadyInHandDoesNotRequireAnotherSelection() {
        var s = new Snapshot();
        s.self.hp = s.self.maxHit = 4;
        s.inv.slots.put(ItemIds.TOTEM, 1);
        s.inv.selected = 5;
        s.inv.hotbarItems[5] = ItemIds.TOTEM;
        var swap = new OffhandSwap(new Dist.Fixed(0));
        assertEquals(0, swap.protectionIn(s, DefenceHands.slot(s)));
        var skill = new TotemSwap(swap);
        var run = new SkillRun(skill, null, Band.REFLEX, 0, 0, null);
        var c = new SkillContext(s, null, null, habit(9), null, Rng.of(new java.util.Random(8)));
        var out = new ArrayList<Intent>();
        skill.tick(run, c, out::add);
        assertEquals(OffhandSwap.F, out.getFirst().get(Channel.HOTBAR));
    }

    @Test void droppingTheBidCannotRerollAQuickerJudgement() {
        var s = new Snapshot();
        s.self.hp = 20;
        s.inv.offhand = ItemIds.SHIELD;
        s.inv.slots.put(ItemIds.TOTEM, 3);
        s.smashDue = 105;
        s.smashDamage = 30;
        int[] draws = {0};
        var swap = new OffhandSwap((Dist.Custom) rng -> draws[0]++ == 0 ? 5 : 1);
        var panic = new TotemSwap(swap);
        var home = new EquipmentNormalizer(swap);
        var first = new SkillRun(panic, null, Band.REFLEX, 0, 0, null);
        var second = new SkillRun(home, null, Band.BASELINE, 1, 0, null);
        var c = new SkillContext(s, null, null, habit(9), null, Rng.of(new java.util.Random(8)));
        var out = new ArrayList<Intent>();
        for (s.tick = 100; s.tick <= 105; s.tick++) {
            panic.tick(first, c, out::add);
            home.tick(second, c, out::add);
            assertTrue(out.isEmpty(), "too late to change hands at " + s.tick);
        }
        assertEquals(1, draws[0]);
    }

    @Test void guardingALaterHitCannotPayForAnEarlierLethalLanding() {
        var s = new Snapshot();
        s.self.hp = 7;
        s.inv.offhand = ItemIds.SHIELD;
        s.inv.slots.put(ItemIds.TOTEM, 3);
        s.smashDue = s.tick + 5;
        s.smashDamage = 17;
        s.smashCovered = 1;
        s.descend.probed = s.descend.falling = true;
        s.descend.landTicks = 2;
        assertTrue(TotemDemand.wants(s, 10, 1, habit(9)));
        s.descend.landTicks = 8;
        assertFalse(TotemDemand.wants(s, 10, 1, habit(9)));
    }

    @Test void seeingTheWeaponChangesTheSamePossibleHit() {
        var s = new Snapshot();
        s.self.hp = 20;
        s.inv.slots.put(ItemIds.TOTEM, 3);
        s.smashDue = s.tick + 3;
        s.smashDamage = 17;
        assertTrue(TotemDemand.wants(s, 0, 1, habit(9)));
        s.smashChance = 0.5;
        assertFalse(TotemDemand.wants(s, 0, 1, habit(9)));
    }

    @Test void onlyATotemWithinReachCanPayForTheObservedHit() {
        var s = new Snapshot();
        s.tick = 70;
        s.self.hp = 20;
        s.smashDue = s.tick + 1;
        s.smashDamage = 30;
        s.inv.selected = 0;
        s.inv.fetchTicks = 4;
        s.inv.packSlots.put(ItemIds.TOTEM, 16);
        var swap = new OffhandSwap(new Dist.Fixed(0));
        var h = habit(9);
        assertFalse(TotemDemand.wants(s, 0, swap.protectionIn(s, -1), h));
        s.smashDue++;
        assertEquals(2, swap.protectionIn(s, -1));
        assertTrue(TotemDemand.wants(s, 0, swap.protectionIn(s, -1), h));
        s.inv.packSlots.clear();
        s.inv.slots.put(ItemIds.TOTEM, 3);
        assertTrue(TotemDemand.wants(s, 0, swap.protectionIn(s, 3), h));
        s.smashDamage = 3;
        assertFalse(TotemDemand.wants(s, 0, 1, h));
        s.smashDamage = 30;
        s.smashDue = s.tick - 1;
        assertFalse(TotemDemand.wants(s, 0, 1, h));
    }

    @Test void aBiteThatCanLandBeforeTheFallChangesTheSameExchange() {
        var s = new Snapshot();
        s.self.hp = 9;
        s.self.maxHp = 20;
        s.self.activeConsumable = s.self.usingItem = true;
        s.self.activeItem = ItemIds.ENCHANTED_APPLE;
        s.inv.healSelector = ItemIds.HEAL_ENCHANTED;
        s.inv.slots.put(ItemIds.HEAL_ENCHANTED, 0);
        s.inv.slots.put(ItemIds.ENCHANTED_APPLE, 0);
        s.inv.slots.put(ItemIds.TOTEM, 1);
        s.descend.probed = s.descend.falling = true;
        s.descend.landTicks = 5;
        s.self.useLeft = 3;
        assertFalse(TotemDemand.wants(s, 14, 1, habit(9)));
        s.self.useLeft = 6;
        assertTrue(TotemDemand.wants(s, 14, 1, habit(9)));
    }

    @Test void existingAirborneHotbarTotemUsesTheSameReflexAndMenuDoesNotStealItsInventoryTransaction() {
        var s=new Snapshot();s.self.hp=1;s.self.absorption=8;s.self.maxHit=11;s.self.onGround=false;s.self.gliding=true;
        s.inv.slots.put(ItemIds.TOTEM,2);s.inv.selected=2;s.inv.cursorEmpty=true;
        var skill=new TotemSwap(new OffhandSwap(new Dist.Fixed(0)));
        var run=new SkillRun(skill,null,Band.REFLEX,0,0,null);
        var c=new SkillContext(s,null,null,habit(9),null,Rng.of(new java.util.Random(1)));
        var out=new ArrayList<Intent>();s.descend.screenOpen=true;skill.tick(run,c,out::add);assertTrue(out.isEmpty());
        s.descend.screenOpen=false;skill.tick(run,c,out::add);
        assertEquals(1,out.size());assertEquals(OffhandSwap.F,out.get(0).get(Channel.HOTBAR));
        assertFalse(out.get(0).has(Channel.MOVE_PLANAR));assertFalse(out.get(0).has(Channel.LOOK));
    }

    @org.junit.jupiter.api.Test
    void fallingCountsAsTheHitAboutToLand() {
        org.junit.jupiter.api.Assertions.assertEquals(0f, TotemDemand.fallHit(true, false, false, false, false, 40), "on the ground");
        org.junit.jupiter.api.Assertions.assertEquals(0f, TotemDemand.fallHit(false, true, false, false, false, 40), "gliding");
        org.junit.jupiter.api.Assertions.assertEquals(0f, TotemDemand.fallHit(false, false, true, false, false, 40), "in water");
        org.junit.jupiter.api.Assertions.assertEquals(0f, TotemDemand.fallHit(false, false, false, false, false, 3), "a safe drop");
        org.junit.jupiter.api.Assertions.assertEquals(17f, TotemDemand.fallHit(false, false, false, false, false, 20), "20 blocks = 17 damage");
    }
}
