package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 左键用哪件、破盾用哪件都从原版属性估出来，没有一条规则认名字 */
class ArmsTest {
    private final Fix f = new Fix();

    ArmsTest() {
        f.snap.inv.slots.clear();
        f.snap.inv.arms = new MeleeArm[36];
    }

    private MeleeArm put(MeleeArm a) {
        f.snap.inv.arms[a.slot()] = a;
        f.snap.inv.choice = null;
        (a.slot() < 9 ? f.snap.inv.slots : f.snap.inv.packSlots).putIfAbsent(a.id(), a.slot());
        if (a.cls() != null) (a.slot() < 9 ? f.snap.inv.slots : f.snap.inv.packSlots).putIfAbsent("#" + a.cls(), a.slot());
        return a;
    }

    private MeleeArm main() {
        f.snap.inv.choice = null;
        return Arms.main(f.snap, f.habits);
    }

    private MeleeArm breaker() {
        f.snap.inv.choice = null;
        return Arms.breaker(f.snap, f.habits);
    }

    private static MeleeArm sword(int slot, double damage) { return new MeleeArm(slot, "sword", "minecraft:sword_" + slot, damage, 12.5, 0, 0); }
    private static MeleeArm axe(int slot, double damage) { return new MeleeArm(slot, "axe", "minecraft:axe_" + slot, damage, 20, 0, 100); }
    private static MeleeArm mace(int slot, int breach) { return new MeleeArm(slot, "mace", "minecraft:mace", 6, 20 / .6, breach, 0); }
    private static MeleeArm hammer(int slot, int disable) { return new MeleeArm(slot, null, "some:hammer", 4, 30, 0, disable); }

    private void netherite() {
        f.target().armor = 20;
        f.target().toughness = 12;
    }

    @Test
    void aWeaponNobodyNamedBreaksTheShieldBecauseItsComponentSaysSo() {
        put(sword(0, 11));
        put(hammer(5, 100));
        f.target().blocking = true;
        var breaker = new AxeBreak(Fix.AIM);
        var c = f.ctx(Fix.NONE);
        assertTrue(breaker.ready(c));
        f.target().crosshair = true;
        assertNotNull(breaker.tick(breaker.start(c), c, f));
        assertEquals(new HotbarSlot(5), f.with(Channel.MOUSE_L).get(Channel.HOTBAR));

        put(hammer(5, 0));
        assertFalse(breaker.ready(c), "the same item without the component breaks nothing");
    }

    @Test
    void theSameWeaponInTheBackpackIsFetchedByItsOwnName() {
        put(sword(0, 11));
        put(hammer(20, 100));
        assertEquals("some:hammer", new AxeBreak(Fix.AIM).moveItem(f.ctx(Fix.NONE)));
    }

    @Test
    void theBestWeaponLeavesTheBackpackOnlyIfTheHotbarWouldKeepIt() {
        var normalizer = new io.github.noncontextual.playerecho.brain.skill.reflex.EquipmentNormalizer(null);
        put(axe(1, 10));
        f.snap.inv.mainKinds[1] = "AXE";
        put(sword(20, 11));
        f.snap.inv.mainKinds[20] = "SWORD";
        assertEquals("#sword", normalizer.moveItem(f.ctx(Fix.NONE)));
        f.snap.inv.mainKinds[3] = "SWORD";
        assertNull(normalizer.moveItem(f.ctx(Fix.NONE)), "a second sword is worth nothing on the hotbar");
        f.snap.inv.mainKinds[3] = null;
        f.snap.inv.mainKinds[20] = "OTHER";
        assertNull(normalizer.moveItem(f.ctx(Fix.NONE)), "so is a weapon the category table does not know");
    }

    @Test
    void breakingIsWorthItOnlyWhenTheOpeningPaysForTheTwoSwaps() {
        netherite();
        put(sword(0, 11));
        put(axe(1, 13));
        f.target().raising = true;
        assertEquals(1, breaker().slot());
        put(axe(1, 13));
        f.snap.inv.arms[1] = new MeleeArm(1, "axe", "minecraft:axe_1", 13, 20, 0, 20);
        assertNull(breaker(), "one second without a shield is gone before the sword is charged again");
        put(axe(1, 13));
        f.snap.foeEhp = 1;
        assertNull(breaker(), "one more hit kills him: keep swinging");
        f.target().raiseTicks = 200;
        assertEquals(1, breaker().slot(), "he never lowers it: that hit will not land by waiting");
    }

    @Test
    void theLongerDisableWinsAndTheOneInHandNeedsNoSwap() {
        put(sword(0, 11));
        put(axe(1, 13));
        put(hammer(2, 200));
        f.snap.foeEhp = 200;
        assertEquals(2, breaker().slot());
        put(hammer(2, 100));
        f.snap.inv.selected = 2;
        assertEquals(2, breaker().slot(), "equal disable: the one already in hand");
    }

    @Test
    void groundWeaponIsTheMostDamageThroughThisArmour() {
        netherite();
        put(sword(0, 11));
        put(axe(1, 13));
        put(mace(2, 4));
        f.snap.inv.selected = 8;
        assertEquals(0, main().slot(), "sharp netherite sword");
        var iron = put(sword(0, 6));
        f.snap.inv.arms[1] = null;
        var mace = f.snap.inv.arms[2];
        assertEquals(1.488 / 12.5, iron.rate(f.target()), 1e-3);
        assertEquals(5.088 / 33.33, mace.rate(f.target()), 1e-3);
        f.target().dist = 20;
        f.target().inReach = false;
        assertEquals(2, main().slot(), "breach IV against full netherite outdoes a bare iron sword once the swap is free");
        f.target().armor = f.target().toughness = 0;
        assertEquals(0, main().slot(), "the same two against a bare target");
    }

    @Test
    void aChargedWeaponInHandGetsItsHitBeforeTheSwap() {
        netherite();
        put(sword(0, 11));
        put(axe(1, 13));
        f.snap.inv.selected = 1;
        f.snap.self.attackPerTick = 20;
        f.snap.self.attackProgress = 1;
        assertEquals(1, main().slot());
        f.snap.self.attackProgress = 0;
        assertEquals(0, main().slot(), "just swung: change now");
    }

    @Test
    void aRaisedShieldKeepsTheAxeThatIsAlreadyInHand() {
        netherite();
        put(sword(0, 11));
        put(axe(1, 13));
        f.snap.inv.selected = 1;
        f.snap.self.attackPerTick = 20;
        f.snap.self.attackProgress = 0.3f;
        assertEquals(0, main().slot());
        f.target().raising = true;
        assertEquals(1, main().slot());
        f.snap.inv.selected = 0;
        f.snap.self.attackPerTick = 12.5f;
        f.target().raiseTicks = 200;
        assertEquals(0, main().slot(), "changing hands to break belongs to AxeBreak");
    }

    @Test
    void tasteOnlyDecidesBetweenNearEquals() {
        f.snap.targets.clear();
        put(sword(0, 8));
        put(axe(1, 12.5));
        HabitView likesAxe = new HabitView() {
            public double num(String key, double fallback) { return fallback; }
            public String str(String key, String fallback) { return key.equals("mace.groundWeapon") ? "axe" : fallback; }
        };
        assertEquals(0, main().slot());
        f.snap.inv.choice = null;
        assertEquals(1, Arms.main(f.snap, likesAxe).slot(), "25.6 against 25 over the window");
        put(axe(1, 10));
        f.snap.inv.choice = null;
        assertEquals(0, Arms.main(f.snap, likesAxe).slot(), "25.6 against 20");
    }

    @Test
    void oneSnapshotIsScoredOnce() {
        put(sword(0, 11));
        var first = Arms.main(f.snap, f.habits);
        f.snap.inv.arms[0] = null;
        assertSame(first, Arms.main(f.snap, f.habits));
    }

    @Test
    void aSecondSwordIsReachedByItsSlot() {
        put(sword(0, 6));
        put(sword(4, 11));
        assertEquals(new HotbarSlot(4), MeleeSkill.mainWeapon(f.ctx(Fix.NONE)));
    }
}
