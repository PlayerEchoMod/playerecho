package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 附魔金苹果是 HEAL 物品（docs/SKILLS.md §4.7 Eat，2026-10-26）：普通金苹果优先；快捷栏没有普通的就吃附魔的；
 * 血量（health + 吸收）≤ retreatHp.enter 时按习惯 heal.enchantedApple（emergency 吃附魔的、save 先吃普通的）
 */
class EnchantedAppleTest {
    private final EatFix f = new EatFix();
    private final Sustain sustain = new Sustain(Sustain.SILENT);
    private final SkillRun mount = new SkillRun(sustain, null, Band.MAIN, 3, 0, null);

    private boolean tick() {
        sustain.tick(mount, new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3), f);
        return sustain.active();
    }

    /** 快捷栏两种都有：#heal 是普通金苹果的格（宿主按 Survival.healSlot 填），#heal.enchanted 是附魔的格 */
    private void both() {
        f.snap.inv.slots.put(ItemIds.HEAL, 2);
        f.snap.inv.slots.put(ItemIds.HEAL_ENCHANTED, 6);
        f.snap.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        f.snap.inv.counts.put(ItemIds.ENCHANTED_APPLE, 4);
    }

    /** 只有附魔金苹果：#heal 落到附魔的那一格（Survival.healSlot），HEAL 照常开吃、确认、吃完 */
    @Test
    void onlyEnchantedApplesHeal() {
        f.snap.inv.slots.put(ItemIds.HEAL, 6);
        f.snap.inv.slots.put(ItemIds.HEAL_ENCHANTED, 6);
        f.snap.inv.counts.remove(ItemIds.GOLDEN_APPLE);
        f.snap.inv.counts.put(ItemIds.ENCHANTED_APPLE, 4);
        f.snap.primary = "sustain";
        f.snap.self.hp = 12;
        f.noEnemy();
        assertTrue(tick());
        assertEquals(ItemIds.HEAL, f.get(Channel.HOTBAR));
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
        f.next();
        f.eating(ItemIds.ENCHANTED_APPLE, 31);
        assertTrue(tick(), "确认步接受附魔金苹果：不是进食卡死");
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
        assertEquals(ItemIds.ENCHANTED_APPLE, sustain.eat().item());
        for (int left = 30; left > 0; left--) {
            f.next();
            f.eating(ItemIds.ENCHANTED_APPLE, left);
            assertTrue(tick());
        }
        f.next();
        f.idle();
        f.snap.self.ate = ItemIds.ENCHANTED_APPLE;
        f.snap.primary = null;
        tick();
        assertNull(sustain.current());
        assertEquals(Eat.Outcome.FINISHED, sustain.eat().outcome());
    }

    /** 两种都有、血量在逃逸线以上：不论习惯，先吃普通金苹果 */
    @Test
    void normalAppleFirstAboveEscapeLine() {
        both();
        f.snap.situation = Situation.HEAL;
        f.snap.self.hp = 9;
        f.noEnemy();
        for (String habit : new String[]{"emergency", "save"}) {
            f.habits.strs.put("heal.enchantedApple", habit);
            Eat eat = new Eat();
            SkillContext c = f.ctx(Purpose.HEAL);
            eat.tick(eat.start(c), c, f);
            assertEquals(ItemIds.HEAL, f.get(Channel.HOTBAR), habit);
            f.next();
        }
    }

    /** 逃逸线以下（health + 吸收 ≤ retreatHp.enter）：emergency 吃附魔的，save 照样先吃普通的；吸收值把血量抬过线就不算紧急 */
    @Test
    void belowEscapeLineHabitDecides() {
        both();
        f.snap.situation = Situation.HEAL;
        f.snap.self.hp = 8;
        f.noEnemy();
        f.habits.strs.put("heal.enchantedApple", "emergency");
        assertEquals(ItemIds.HEAL_ENCHANTED, press());
        f.habits.strs.put("heal.enchantedApple", "save");
        assertEquals(ItemIds.HEAL, press());
        f.habits.strs.put("heal.enchantedApple", "emergency");
        f.snap.self.hp = 5;
        f.snap.self.absorption = 4;
        assertEquals(ItemIds.HEAL, press(), "5 + 4 吸收 > 8");
    }

    private Object press() {
        f.next();
        Eat eat = new Eat();
        SkillContext c = f.ctx(Purpose.HEAL);
        eat.tick(eat.start(c), c, f);
        return f.get(Channel.HOTBAR);
    }

    /** 附魔金苹果的 k 同普通金苹果（32）：对手贴近也吃完 */
    @Test
    void enchantedAppleIsFinishedWhenTargetClosesIn() {
        both();
        f.snap.self.hp = 6;
        f.habits.strs.put("heal.enchantedApple", "emergency");
        Eat eat = new Eat();
        SkillContext c = f.ctx(Purpose.HEAL);
        SkillRun r = eat.start(c);
        eat.tick(r, c, f);
        assertEquals(ItemIds.HEAL_ENCHANTED, f.get(Channel.HOTBAR));
        f.next();
        f.eating(ItemIds.ENCHANTED_APPLE, 31);
        f.enemy(2.0);
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
        assertNull(eat.outcome());
    }

    /** FEED 不吃附魔金苹果；BUFF 只用普通金苹果 */
    @Test
    void feedAndBuffLeaveEnchantedApplesAlone() {
        assertFalse(Eat.matches(Purpose.FEED, ItemIds.ENCHANTED_APPLE));
        assertTrue(Eat.matches(Purpose.HEAL, ItemIds.ENCHANTED_APPLE));
        f.snap.inv.slots.clear();
        f.snap.inv.slots.put(ItemIds.HEAL, 6);
        f.snap.inv.slots.put(ItemIds.HEAL_ENCHANTED, 6);
        f.snap.inv.slots.put(ItemIds.ENCHANTED_APPLE, 6);
        Eat eat = new Eat();
        assertFalse(eat.ready(f.ctx(Purpose.BUFF)));
        assertTrue(eat.ready(f.ctx(Purpose.HEAL)));
        f.snap.inv.slots.put(ItemIds.GOLDEN_APPLE, 2);
        f.snap.inv.slots.put(ItemIds.HEAL, 2);
        assertTrue(eat.ready(f.ctx(Purpose.BUFF)));
    }

    /** AC-PA-2②：习惯 topUp 满血、吸收 0、目标 8 格外 → 吃附魔金苹果补吸收 */
    @Test
    void topUpEatsEnchantedAtFullHealth() {
        both();
        f.snap.situation = Situation.ENGAGE;
        f.snap.self.hp = 20;
        f.snap.self.absorption = 0;
        f.enemy(8);
        f.habits.strs.put("heal.enchantedApple", "topUp");
        f.next();
        assertTrue(tick(), "topUp at full health starts eating");
        assertEquals(ItemIds.HEAL_ENCHANTED, f.get(Channel.HOTBAR));
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
        assertEquals(Purpose.BUFF, sustain.current().purpose);
    }

    /** topUp 不补：吸收 > 0、不满血、目标 3 格内没被击退、没有附魔金苹果、没有目标；习惯 save / emergency 不补 */
    @Test
    void topUpOnlyWhenFullAndSafe() {
        String[][] cases = {{"absorption"}, {"hurt"}, {"close"}, {"none"}, {"noTarget"}, {"save"}, {"emergency"}};
        for (String[] c : cases) {
            EatFix g = new EatFix();
            g.snap.inv.slots.put(ItemIds.HEAL, 2);
            g.snap.inv.slots.put(ItemIds.HEAL_ENCHANTED, 6);
            g.snap.inv.counts.put(ItemIds.ENCHANTED_APPLE, 4);
            g.snap.situation = Situation.ENGAGE;
            g.snap.self.hp = 20;
            g.snap.self.absorption = 0;
            g.enemy(8);
            g.habits.strs.put("heal.enchantedApple", "topUp");
            switch (c[0]) {
                case "absorption" -> g.snap.self.absorption = 4;
                case "hurt" -> g.snap.self.hp = 19;
                case "close" -> g.snap.targets.set(0, EatFix.swordsman(2));
                case "none" -> g.snap.inv.slots.remove(ItemIds.HEAL_ENCHANTED);
                case "noTarget" -> g.noEnemy();
                default -> g.habits.strs.put("heal.enchantedApple", c[0]);
            }
            Sustain s2 = new Sustain(Sustain.SILENT);
            s2.tick(new SkillRun(s2, null, Band.MAIN, 3, 0, null), new SkillContext(g.snap, null, EatFix.EAT_L, g.habits, null, g.rng, 3), g);
            assertFalse(s2.active(), c[0] + ": must not top up");
        }
    }

    /** topUp 残血时同 emergency：直接吃附魔的 */
    @Test
    void topUpBelowEscapeLineEatsEnchanted() {
        both();
        f.snap.situation = Situation.HEAL;
        f.snap.self.hp = 8;
        f.noEnemy();
        f.habits.strs.put("heal.enchantedApple", "topUp");
        assertEquals(ItemIds.HEAL_ENCHANTED, press());
    }
}
