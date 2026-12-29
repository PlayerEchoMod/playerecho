package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** 0.9.3 F4（AC-BREACH-SWAP-1）：剑切破甲锤的条件逐项、档位份额、跳劈 / 疾跑一击出手捆、下一 tick 切回 */
class BreachSwapTest {
    private static final int BREACH = 6;

    /** 档 3、会切、手上是剑、快捷栏 6 格是破甲锤（主锤密度在 5 格）、对手四件下界合金、蓄满、没举盾、不在无敌帧 */
    private static Fix eligible() {
        Fix f = new Fix();
        f.habits.nums.put("breachSwap.use", 1.0);
        f.habits.nums.put("tier.quickSwap", 3.0);
        f.snap.self.mainHandClass = "sword";
        f.snap.self.attackProgress = 1f;
        f.snap.mace.mace = 5;
        f.snap.mace.maceBreach = BREACH;
        f.snap.mace.breach = 4;
        f.target().armor = 20;
        f.target().toughness = 8;
        f.snap.inv.heldBase = 8;
        f.snap.inv.heldDamage = 11;
        f.target().hurtTime = 0;
        return f;
    }

    private static Object hand(Fix f) {
        return new BreachSwap().hand(new SkillRun(new PlainHit(Fix.AIM), null, Band.MAIN, 1, 0, null), f.ctx(Fix.NONE), ItemIds.SWORD);
    }

    @Test
    void swapsToTheBreachMaceWhenEveryConditionHolds() {
        assertEquals(new HotbarSlot(BREACH), hand(eligible()));
        Fix half = eligible();
        half.target().armor = 14;
        half.target().toughness = 6;
        half.target().glintPieces = 0;
        assertEquals(new HotbarSlot(BREACH), hand(half), "两件下界合金：多打的够抵下一击晚的 2 tick");
    }

    @Test
    void eachConditionAloneKeepsTheSword() {
        java.util.Map<String, Consumer<Fix>> breaks = new java.util.LinkedHashMap<>();
        breaks.put("只有不带破甲的锤（MaceProbe：没有第二把时 breach 读主锤）", f -> {
            f.snap.mace.maceBreach = -1;
            f.snap.mace.breach = 0;
        });
        breaks.put("一把锤都没有", f -> {
            f.snap.mace.maceBreach = -1;
            f.snap.mace.mace = -1;
            f.snap.mace.breach = 0;
        });
        breaks.put("破甲锤只在背包", f -> {
            f.snap.mace.maceBreach = -1;
            f.snap.mace.mace = -1;
            f.snap.mace.breach = 0;
            f.snap.mace.maceBreachInv = 20;
        });
        breaks.put("无甲：锤上没有锋利，反而少打", f -> f.target().armor = f.target().toughness = 0);
        breaks.put("皮甲：多打的不够抵下一击晚的 2 tick", f -> {
            f.target().armor = 7;
            f.target().toughness = 0;
        });
        breaks.put("对手举盾（动画）", f -> f.target().raising = true);
        breaks.put("对手格挡生效", f -> f.target().blocking = true);
        breaks.put("对手还在无敌帧早段", f -> f.target().hurtTime = 6);
        breaks.put("没蓄满", f -> f.snap.self.attackProgress = 0.85f);
        breaks.put("手上不是剑（属性不是剑的）", f -> f.snap.self.mainHandClass = "axe");
        breaks.put("在用物品", f -> f.snap.self.usingItem = true);
        breaks.put("换副手的选格锁", f -> f.snap.inv.slotLock = 1);
        breaks.put("看不见对手", f -> f.target().visible = false);
        breaks.put("习惯不会", f -> f.habits.nums.put("breachSwap.use", 0.0));
        breaks.put("档 1", f -> f.habits.nums.put("tier.quickSwap", 1.0));
        for (var e : breaks.entrySet()) {
            Fix f = eligible();
            e.getValue().accept(f);
            assertEquals(ItemIds.SWORD, hand(f), e.getKey());
        }
        Fix axe = eligible();
        assertEquals(ItemIds.AXE, new BreachSwap().hand(new SkillRun(new PlainHit(Fix.AIM), null, Band.MAIN, 1, 0, null), axe.ctx(Fix.NONE), ItemIds.AXE),
                "出手武器不是剑不切");
    }

    @Test
    void singleMaceThatCarriesBreachCounts() {
        Fix f = eligible();
        f.snap.mace.mace = 5;
        f.snap.mace.maceBreach = -1;
        f.snap.mace.breach = 4;
        assertEquals(new HotbarSlot(5), hand(f));
    }

    @Test
    void tierThreeAlwaysWithoutDrawingTierTwoAboutHalf() {
        Fix f = eligible();
        f.rng = Rng.seeded(3);
        long before = f.rng.nextLong();
        f.rng = Rng.seeded(3);
        hand(f);
        assertEquals(before, f.rng.nextLong(), "档 3 不抽随机数");
        Fix two = eligible();
        two.habits.nums.put("tier.quickSwap", 2.0);
        two.rng = Rng.seeded(11);
        BreachSwap b = new BreachSwap();
        SkillRun r = new SkillRun(new PlainHit(Fix.AIM), null, Band.MAIN, 1, 0, null);
        int n = 4000;
        for (int i = 0; i < n; i++) b.hand(r, two.ctx(Fix.NONE), ItemIds.SWORD);
        assertEquals(0.5, b.swaps / (double) n, 0.03);
        assertEquals(0, BreachSwap.rate(eligible().habits) - 1, 1e-9);
    }

    @Test
    void swapsBackTheNextTickOnlyWhileTheMaceIsStillHeld() {
        Fix f = eligible();
        BreachSwap b = new BreachSwap();
        SkillRun strike = new SkillRun(new CritTiming(Fix.AIM), null, Band.MAIN, 1, 0, null);
        f.snap.tick = 100;
        assertEquals(new HotbarSlot(BREACH), b.hand(strike, f.ctx(Fix.NONE), ItemIds.SWORD));
        b.settle(f.ctx(Fix.NONE), f);
        assertTrue(f.out.isEmpty(), "出手那一 tick 不切回");
        f.next();
        f.snap.inv.selected = BREACH;
        assertEquals("sword", b.handClass(f.ctx(Fix.NONE)), "切回途中选招 / 跳劈节奏按剑算");
        f.snap.self.attackPerTick = 33.33f;
        assertEquals(12.5f, b.perTick(f.ctx(Fix.NONE)), 1e-6, "切回那一 tick 快照攻速是锤的，下一击按剑的冷却推");
        f.snap.self.attackPerTick = 12.5f;
        b.settle(f.ctx(Fix.NONE), f);
        Intent back = f.with(Channel.HOTBAR);
        assertNotNull(back, "下一 tick 切回");
        assertEquals(ItemIds.SWORD, back.get(Channel.HOTBAR));
        assertSame(strike, back.owner(), "记在出手的运行名下");
        assertNull(back.get(Channel.MOUSE_L));
        // 被别的选格换走了（或切回生效了）：不再管
        f.next();
        f.snap.inv.selected = 1;
        b.settle(f.ctx(Fix.NONE), f);
        assertTrue(f.out.isEmpty());
        assertFalse(b.pending());
        assertNull(b.handClass(f.ctx(Fix.NONE)));
        // 一直被压着拿锤：BACK_WINDOW 之后放手
        f.snap.tick = 200;
        b.hand(strike, f.ctx(Fix.NONE), ItemIds.SWORD);
        f.snap.inv.selected = BREACH;
        f.snap.tick = 200 + BreachSwap.BACK_WINDOW + 1;
        f.out.clear();
        b.settle(f.ctx(Fix.NONE), f);
        assertTrue(f.out.isEmpty());
        assertFalse(b.pending());
    }

    @Test
    void fallingCritStrikeCarriesTheBreachMaceInItsClickBundle() {
        Fix f = eligible();
        CritTiming crit = new CritTiming(Fix.AIM);
        BreachSwap b = new BreachSwap();
        crit.breach(b);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        f.snap.self.onGround = false;
        f.snap.self.fallDistance = 0.4;
        f.target().crosshair = true;
        assertEquals(Status.SUCCESS, crit.tick(r, c, f));
        Intent click = f.with(Channel.MOUSE_L);
        assertEquals(Button.CLICK, click.get(Channel.MOUSE_L));
        assertEquals(new HotbarSlot(BREACH), click.get(Channel.HOTBAR), "数字键与左键同一捆");
        assertEquals(1, b.swaps);
        // 主技能槽下一 tick 调 afterStrike：切回剑
        f.next();
        f.snap.inv.selected = BREACH;
        crit.afterStrike(c, f);
        assertEquals(ItemIds.SWORD, f.get(Channel.HOTBAR));
        // 对无甲的靶：照拿剑
        Fix bare = eligible();
        bare.target().armor = 0;
        CritTiming crit2 = new CritTiming(Fix.AIM);
        crit2.breach(new BreachSwap());
        SkillContext c2 = bare.ctx(Fix.CRIT);
        SkillRun r2 = crit2.start(c2);
        bare.snap.self.onGround = false;
        bare.snap.self.fallDistance = 0.4;
        bare.target().crosshair = true;
        assertEquals(Status.SUCCESS, crit2.tick(r2, c2, bare));
        assertEquals(ItemIds.SWORD, bare.with(Channel.MOUSE_L).get(Channel.HOTBAR));
    }

    @Test
    void onlyActualSprintOrCriticalMotionSwapsRegardlessOfEntry() {
        Fix f = eligible();
        SprintHit sprint = new SprintHit(Fix.AIM);
        sprint.breach(new BreachSwap());
        SkillContext c = f.ctx(Fix.SPRINT);
        SkillRun r = sprint.start(c);
        f.snap.self.sprinting = true;
        f.snap.self.sinceSwing = 20;
        f.target().crosshair = true;
        assertEquals(Status.SUCCESS, sprint.tick(r, c, f));
        assertEquals(new HotbarSlot(BREACH), f.with(Channel.MOUSE_L).get(Channel.HOTBAR));
        Fix p = eligible();
        PlainHit plain = new PlainHit(Fix.AIM);
        plain.breach(new BreachSwap());
        SkillContext pc = p.ctx(Fix.NONE);
        SkillRun pr = plain.start(pc);
        p.target().crosshair = true;
        p.snap.self.sinceSwing = 20;
        assertEquals(Status.SUCCESS, plain.tick(pr, pc, p));
        assertEquals(ItemIds.SWORD, p.with(Channel.MOUSE_L).get(Channel.HOTBAR));
        p.out.clear();
        p.snap.self.sprinting = true;
        p.snap.inv.heldBase = 8;
        p.snap.inv.heldDamage = 11;
        p.target().armor = 20;
        p.target().toughness = 12;
        var estimate = ChaseUtility.situation(pc);
        assertEquals(2, estimate.swapTicks());
        assertTrue(estimate.critical() > estimate.sprint() && estimate.sprint() > 1);
        assertEquals(Status.SUCCESS, plain.tick(plain.start(pc), pc, p));
        assertEquals(new HotbarSlot(BREACH), p.with(Channel.MOUSE_L).get(Channel.HOTBAR));
    }
}
