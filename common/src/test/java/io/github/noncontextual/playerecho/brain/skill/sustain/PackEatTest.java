package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * hotbar_v2 §1 可行 / 出手拆开（吃）：金苹果 / 食物只在背包主区也算可行；被选中要开吃时 Sustain 报招式物品，由 Brain 的统一前奏先取上快捷栏
 */
class PackEatTest {
    private final EatFix f = new EatFix();
    private final Sustain sustain = new Sustain(Sustain.SILENT);
    private final SkillRun mount = new SkillRun(sustain, null, Band.MAIN, 3, 0, null);

    private SkillContext ctx() {
        return new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3);
    }

    /** 金苹果只在背包主区 14 格（#heal 的 packSlots），快捷栏没有 */
    private void applesInThePack() {
        f.snap.inv.slots.remove(ItemIds.HEAL);
        f.snap.inv.packSlots.put(ItemIds.HEAL, 14);
        f.snap.inv.packSlots.put(ItemIds.GOLDEN_APPLE, 14);
    }

    @Test void applesOnlyInThePackAreFeasibleForHealing() {
        applesInThePack();
        f.snap.self.hp = 12;
        f.noEnemy();
        assertTrue(new Eat().ready(f.ctx(Purpose.HEAL)), "feasible = carried anywhere");
        assertTrue(sustain.feasible(ctx()), "the HEAL candidate stays feasible");
        f.snap.inv.packSlots.clear();
        assertFalse(new Eat().ready(f.ctx(Purpose.HEAL)), "not carried at all: infeasible as before");
    }

    @Test void chosenToHealWithApplesInThePackAsksTheBrainToFetchThemFirst() {
        applesInThePack();
        f.snap.self.hp = 12;
        f.noEnemy();
        f.snap.primary = "sustain";
        assertEquals(ItemIds.HEAL, sustain.moveItem(ctx()), "fetch #heal before biting");
        f.snap.inv.slots.put(ItemIds.HEAL, 2);
        assertNull(sustain.moveItem(ctx()), "already on the hotbar: nothing to fetch");
    }

    @Test void notChosenAndNotHungryAsksForNothing() {
        applesInThePack();
        f.snap.self.hp = 12;
        f.noEnemy();
        f.snap.primary = null;
        assertNull(sustain.moveItem(ctx()));
    }

    @Test void hungryWithFoodOnlyInThePackFetchesFood() {
        f.snap.inv.slots.remove(ItemIds.FOOD);
        f.snap.inv.packSlots.put(ItemIds.FOOD, 30);
        f.snap.self.hp = 20;
        f.snap.self.food = 6;
        f.noEnemy();
        f.snap.primary = null;
        assertEquals(ItemIds.FOOD, sustain.moveItem(ctx()), "maintenance eating also fetches its food first");
    }

    @Test void whileBitingNothingIsFetched() {
        f.snap.self.hp = 12;
        f.noEnemy();
        f.snap.primary = "sustain";
        sustain.tick(mount, ctx(), f);
        assertNotNull(sustain.current(), "started eating the hotbar apple");
        f.snap.inv.slots.remove(ItemIds.HEAL);
        f.snap.inv.packSlots.put(ItemIds.HEAL, 14);
        assertNull(sustain.moveItem(ctx()), "a running bite is never interrupted by a fetch");
    }
}
