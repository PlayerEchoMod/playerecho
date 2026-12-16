package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.EatMove;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 吃（docs/SKILLS.md §4.7 Eat 的时间线、EatInterrupt）。用途 HEAL 吃金苹果（选择器 #heal：普通金苹果优先，没有才是附魔金苹果；
 * 紧急时按习惯选 #heal.enchanted，见 healSelector），FEED 吃食物（#food），格号由输入层在执行那一 tick 查。
 * 步骤：腾手（手上在用物品就先松右键：客户端在用物品的 tick 丢弃右键按下）→ 按下（选格 + 右键一捆）→ 确认（下一 tick 在吃这一用途的物品：
 * HEAL 两种金苹果之一、FEED 金苹果以外的食物，否则进食卡死 FAILURE）→ 按住（每 tick 占住右键，EatMove 交视角和移动；边走边吃时不交，腿 / 视角归赶路）。按住期间：原版吃完了这件物品
 * （快照 ate，USED 统计）= 吃完；停止使用而没吃完、或在用的换成了别的物品 = 外部中止（切格、右键被松、物品被挪走）；
 * 目标进入 eatInterrupt.dist 且剩余 tick > 打断线 = 放下（EatInterrupt，交松右键；打断线 = k × commit.eat，见 line）。heal.shieldInterleave 未实现（档案里必须是 false）。
 * 吃完、放下、外部中止返回 SUCCESS（不进失败冷却），只有进食卡死和按下捆连续被拒返回 FAILURE；结果见 outcome()。
 * 情境切换不打断：血回到退出线以上也吃完这一口，同旧 Survival.heal。实例状态每兵一份。
 */
public final class Eat implements Skill {

    public enum Outcome { FINISHED, INTERRUPTED, BROKEN, STUCK }

    private static final Range NONE = new Range(0, 0);
    static final int FREE = 0, PRESS = 1, CONFIRM = 2, HOLD = 3;

    private final EatMove move;
    /** 边走边吃（Sustain.walkEat，宿主判）：成立的 tick 不跑 EatMove，腿 / 视角归赶路 */
    private final java.util.function.BooleanSupplier walking;
    /** 这一口的 use 原子（atoms_framework §5 第 2 步：腾手 / 按下 / 确认 / 按住与效果确认都在原子里） */
    private UseAtom use;
    /** 按住中的物品 id */
    private String item;
    private Outcome outcome;
    /** 结束那一 tick 的剩余 tick 与 k（放下时有意义） */
    private int endLeft = -1, endK = -1;
    /** 本 tick 按住时交了移动申请 */
    private boolean moved;

    public Eat() {
        this(null);
    }

    /** grid：本 tick 的只读网格，后退方向避开墙 / 悬崖（EatMove BACK，first_principles_1104 D1）；null = 直线远离 */
    public Eat(java.util.function.Supplier<io.github.noncontextual.playerecho.brain.control.nav.BlockGrid> grid) {
        this(grid, () -> false);
    }

    public Eat(java.util.function.Supplier<io.github.noncontextual.playerecho.brain.control.nav.BlockGrid> grid, java.util.function.BooleanSupplier walking) {
        move = new EatMove(grid);
        this.walking = walking;
    }

    @Override
    public String id() {
        return "eat";
    }

    @Override
    public Set<Purpose> purposes() {
        // EnumSet：Brain.add 取第一个当默认用途，Set.of 的顺序每次启动换盐（determinism.md §4）
        return java.util.EnumSet.of(Purpose.HEAL, Purpose.FEED, Purpose.BUFF);
    }

    /**
     * 身上（整个背包，hotbar_v2 §1）有这一用途、此刻能吃上的物品（{@link #usable}）；HEAL 另要求不在滑翔；BUFF 只吃普通金苹果（附魔金苹果留着回血），习惯 topUp 的兵吃附魔的补吸收（AC-PA-2②）。
     * 只在背包主区的由宿主 Sustain 报招式物品（{@link #item}），Brain 的统一前奏先取上快捷栏再开吃
     */
    @Override
    public boolean ready(SkillContext c) {
        if (c.purpose == Purpose.BUFF) return usable(c.snap, topUp(c) ? ItemIds.HEAL_ENCHANTED : ItemIds.GOLDEN_APPLE);
        // 滑翔中回血吃：每兵 airEat.glide ≥ 0.5 的兵照吃（AC-AIREAT-1；原版滑翔不挡用物品：javap LivingEntity.setCurrentHand / ConsumableComponent.consume 不查 isGliding，滑翔的 travel 不读移动输入）
        return usable(c.snap, selector(c.purpose)) && !(c.purpose == Purpose.HEAL && c.self().gliding && c.habit.num("airEat.glide", 0) < 0.5);
    }

    /**
     * 此刻能吃上（11-07 B3，research/idle_ring_1107 §2.3）：在快捷栏且不在物品冷却（按下用快捷栏格，UseAtom.premise），或只在背包主区（统一前奏能取上来，Fetch.need）。
     * 只在副手的不算：按下只认快捷栏格（noItem），取物把副手当已在手边不取——改前算「有」，回血每 tick 开吃、卡死、站桩
     */
    static boolean usable(Snapshot s, String sel) {
        int slot = s.inv.slotOf(sel);
        if (slot >= 0) {
            String id = s.inv.hotbarItems[slot];
            return id == null || !s.self.itemCooldowns.containsKey(id);
        }
        return s.inv.where(sel).pack();
    }

    /** 这一用途开吃前要取上快捷栏的那件（只在背包主区时；已在手边或没有为 null）：HEAL 两种金苹果任一在手边就不取，普通的优先 */
    static String item(SkillContext c, Purpose p) {
        if (p == Purpose.BUFF) return io.github.noncontextual.playerecho.brain.control.Fetch.need(c.snap, topUp(c) ? ItemIds.HEAL_ENCHANTED : ItemIds.GOLDEN_APPLE);
        if (p == Purpose.FEED) return io.github.noncontextual.playerecho.brain.control.Fetch.need(c.snap, ItemIds.FOOD);
        return io.github.noncontextual.playerecho.brain.control.Fetch.need(c.snap, ItemIds.HEAL, ItemIds.HEAL_ENCHANTED);
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return NONE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    static String selector(Purpose p) {
        return p == Purpose.FEED ? ItemIds.FOOD : ItemIds.HEAL;
    }

    /**
     * 按下那一 tick 选哪种金苹果。#heal 本身普通金苹果优先、快捷栏没有才落到附魔金苹果；另外血量（health + 吸收，同逃逸线口径）
     * ≤ retreatHp.enter 时按每兵习惯 heal.enchantedApple：emergency / topUp = 直接吃附魔的，save = 照样先吃普通的、留着附魔的；
     * BUFF（topUp 满血补吸收）吃附魔的
     */
    static String healSelector(SkillContext c) {
        Snapshot s = c.snap;
        if (s.inv.slotOf(ItemIds.HEAL_ENCHANTED) < 0) return ItemIds.HEAL;
        if (c.purpose == Purpose.BUFF) return topUp(c) ? ItemIds.HEAL_ENCHANTED : ItemIds.HEAL;
        if (c.purpose != Purpose.HEAL) return ItemIds.HEAL;
        // C4（constraints_audit_1212.md）：逃逸线带情境层同一个滞回桶（escapeLow）
        boolean low = s.escapeLow || s.self.hp + s.self.absorption <= c.habit.required("retreatHp.enter");
        String habit = c.habit.str("heal.enchantedApple", "save");
        if ("save".equals(habit)) return ItemIds.HEAL;
        double openRisk = io.github.noncontextual.playerecho.brain.core.BurstThreat.openRisk(s, 32, 0,
                io.github.noncontextual.playerecho.brain.control.route.Primitives.HURT_TICKS);
        if ((low && !io.github.noncontextual.playerecho.brain.core.HealingFood.buffed(s))
                || io.github.noncontextual.playerecho.brain.core.HealingFood.preferEnchanted(s, habit, openRisk)) {
            return "emergency".equals(habit) || "topUp".equals(habit) ? ItemIds.HEAL_ENCHANTED : ItemIds.HEAL;
        }
        return ItemIds.HEAL;
    }

    static boolean topUp(SkillContext c) {
        return "topUp".equals(c.habit.str("heal.enchantedApple", "save"));
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = new SkillRun(this, c.purpose, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
        r.step = c.self().usingItem ? FREE : PRESS;
        use = UseAtom.consume(c.self().usingItem, a -> matches(c.purpose, a), null);
        item = null;
        outcome = null;
        endLeft = endK = -1;
        moved = false;
        return r;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.SelfView self = s.self;
        moved = false;
        if (use.phase() == UseAtom.Phase.PRESS || use.phase() == UseAtom.Phase.FREE && !self.usingItem) {
            if (r.deniedTooLong()) return end(Outcome.STUCK, self, -1, Status.FAILURE);
        }
        Intent it = use.tick(s, r, () -> r.purpose == Purpose.FEED ? ItemIds.FOOD : healSelector(c), true);
        r.step = use.phase().ordinal();
        AtomResult res = use.result();
        if (res != null) {
            // 按下前前提没了 / 确认步没在吃这一用途的物品 = 进食卡死；按住后原版吃完 = 吃完，停用而没吃完 = 外部中止
            if (use.active() == null || "consumeTimeout".equals(res.reason())) return end(Outcome.STUCK, self, -1, Status.FAILURE);
            return end(res.done() ? Outcome.FINISHED : Outcome.BROKEN, self, -1, Status.SUCCESS);
        }
        if (use.phase() != UseAtom.Phase.HOLD) {
            if (it != null) out.submit(it);
            return Status.RUNNING;
        }
        item = use.active();
        double line = line(c, item);
        int k = (int) Math.floor(line);
        // EATSTOP1212（utility_unify_1211.md）：回血吃停不停只归需要层（承诺锁 + suspend）；距离打断只管不在估值口径里的解饿 / 补吸收
        Snapshot.EnemyView t = s.target();
        if (r.purpose != Purpose.HEAL && t != null && t.dist < c.habit.required("eatInterrupt.dist") && self.useLeft > line) {
            out.submit(UseAtom.release(r));
            return end(Outcome.INTERRUPTED, self, k, Status.SUCCESS);
        }
        out.submit(it);
        if (walking.getAsBoolean()) return Status.RUNNING;
        EatMove.Mode mode = "standStill".equals(c.prof.method()) ? EatMove.Mode.NONE : EatMove.mode(c.habit);
        moved = move.fails(c.fails).tick(r, s, c.habit, mode, c.rng, out);
        return Status.RUNNING;
    }

    /** 在吃的是这一用途的物品：HEAL = 两种金苹果之一（#heal / #heal.enchanted），FEED = 金苹果以外的食物（#food 两种都不含） */
    static boolean matches(Purpose p, String active) {
        boolean apple = ItemIds.GOLDEN_APPLE.equals(active) || ItemIds.ENCHANTED_APPLE.equals(active);
        return p == Purpose.FEED ? active != null && !apple : apple;
    }

    /**
     * 生效打断线（D3，AI 助手代定（11-05 夜，作者授权））：剩余 tick ≤ 这条线就吃完，= 物品的 eatInterrupt.k × 每兵 commit.eat。
     * 承诺低的兵剩多少都肯丢（commit.eat 0 = 线 0），承诺 1 的兵按 k（金苹果 32 = 开吃就吃完）。Eat 的放下与 Sustain 的终锁（FINISH_LOCK）都读它，一处定义
     */
    static double line(SkillContext c, String item) {
        return k(c, item) * io.github.noncontextual.playerecho.brain.core.Commitment.of(c.habit, "eat", null);
    }

    /** EatInterrupt 的 k（承诺 1 的兵剩余 tick ≤ k 就吃完）：按物品 id 的路径部分查 eatInterrupt.k.&lt;物品&gt;，没写的按 food */
    static int k(SkillContext c, String item) {
        double food = c.habit.required("eatInterrupt.k.food");
        if (item == null) return (int) food;
        int colon = item.indexOf(':');
        return (int) c.habit.num("eatInterrupt.k." + item.substring(colon + 1), food);
    }

    private Status end(Outcome o, Snapshot.SelfView self, int k, Status st) {
        outcome = o;
        endLeft = self.useLeft;
        endK = k;
        return st;
    }

    /** 按下捆被拒（TotemSwap 同 tick 拿走 HOTBAR）：退回按下步，下一 tick 原样重试；连续被拒超过 MAX_DENIED 在按下步判 FAILURE */
    @Override
    public void denied(SkillRun r, Intent i) {
        // FREE 步等待刚举起的盾满 SHIELD_HOLD 被仲裁器拒松右键时，不计入 PRESS 步的连续被拒，避免盾放下后开吃立刻误判 STUCK
        if (r.step != FREE) r.deniedTicks++;
        if (i.has(Channel.HOTBAR) && r.step == CONFIRM) {
            use.denied();
            r.step = PRESS;
        }
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /** 上一次结束的结果；运行中为 null */
    public Outcome outcome() {
        return outcome;
    }

    public int endLeft() {
        return endLeft;
    }

    public int endK() {
        return endK;
    }

    /** 按住中的物品 id（确认之后才有） */
    public String item() {
        return item;
    }

    public boolean moved() {
        return moved;
    }
}
