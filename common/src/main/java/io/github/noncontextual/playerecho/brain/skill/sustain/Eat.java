package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.EatMove;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 吃（docs/SKILLS.md §4.7 Eat 的时间线、EatInterrupt）。用途 HEAL 吃金苹果（选择器 #heal：普通金苹果优先，没有才是附魔金苹果；
 * 紧急时按习惯选 #heal.enchanted，见 NeedValue.healSelector），FEED 吃食物（#food），格号由输入层在执行那一 tick 查。
 * 步骤：腾手（手上在用物品就先松右键：客户端在用物品的 tick 丢弃右键按下）→ 按下（选格 + 右键一捆）→ 确认（下一 tick 在吃这一用途的物品：
 * HEAL 两种金苹果之一、FEED 金苹果以外的食物，否则进食卡死 FAILURE）→ 按住（每 tick 占住右键，EatMove 交视角和移动；边走边吃时不交，腿 / 视角归赶路）。按住期间：原版吃完了这件物品
 * （快照 ate，USED 统计）= 吃完；停止使用而没吃完、或在用的换成了别的物品 = 外部中止（切格、右键被松、物品被挪走）；
 * 吃到一半放不放由需要层按分数定（剩余 tick 不多于打断线 k × commit.eat 的吃完，见 line）。heal.shieldInterleave 未实现（档案里必须是 false）。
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

    boolean walking() { return walking.getAsBoolean(); }
    /** 这一口的 use 原子（atoms_framework §5 第 2 步：腾手 / 按下 / 确认 / 按住与效果确认都在原子里） */
    private ItemUse use;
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

    @Override
    public boolean ready(SkillContext c) {
        return delay(c, c.purpose, 0) == 0;
    }

    /** 解饿、补吸收占着手值不值：好处对照剩下这几 tick 会挨的、会死的、少打出去的。回血不在这里算，需要层已经比过 */
    static boolean worth(Snapshot s, Purpose p, double ticks) {
        double gain = p == Purpose.FEED ? HealingFood.foodUtility(s, HealingFood.Kind.FOOD, 0) : HealingFood.absorptionGain(s, HealingFood.apple(s));
        return gain > 0 && NeedValue.worth(s, gain, ticks) > 0;
    }

    /** 从现在起第 at tick 想吃 p 那一口，还要等几 tick 才按得下去；没得吃为负。在背包里的那件，取它和冷却同时走 */
    static double delay(SkillContext c, Purpose p, double at) {
        var s = c.snap;
        if (p == Purpose.BUFF && !topUp(c) && HealingFood.apple(s) != HealingFood.Kind.GOLDEN_APPLE) return -1;
        String sel = selector(c, p);
        int slot = s.inv.slotOf(sel);
        var where = s.inv.where(sel);
        if (slot < 0 && !where.pack()) return -1;
        double busy = at + (slot < 0 ? s.inv.fetchTicks : 0), left = 0;
        for (var e : s.self.itemCooldowns.entrySet())
            if (slot >= 0 ? e.getKey().equals(s.inv.hotbarItems[slot]) : s.inv.packSlots.getOrDefault(e.getKey(), -1) == where.slot())
                left = Math.max(0, e.getValue() - busy);
        return left;
    }

    /** 这一用途开吃前要取上快捷栏的那件（只在背包主区时；已在手边或没有为 null）：HEAL 两种金苹果任一在手边就不取，普通的优先 */
    static String item(SkillContext c, Purpose p) {
        return io.github.noncontextual.playerecho.brain.control.Fetch.need(c.snap, selector(c, p));
    }

    static String selector(SkillContext c, Purpose p) {
        if (p == Purpose.BUFF) return topUp(c) ? ItemIds.HEAL_ENCHANTED : ItemIds.HEAL;
        if (p != Purpose.HEAL) return p == Purpose.FEED ? ItemIds.FOOD : ItemIds.HEAL;
        return c.snap.inv.healSelector != null ? c.snap.inv.healSelector : NeedValue.healSelector(c.snap, c.habit);
    }

    static boolean topUp(SkillContext c) {
        return "topUp".equals(c.habit.str("heal.enchantedApple", "save"));
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = new SkillRun(this, c.purpose, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
        r.step = c.self().usingItem ? FREE : PRESS;
        use = ItemUse.consume(c.self().usingItem, a -> matches(c.purpose, a), null);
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
        if (use.phase() == ItemUse.Phase.PRESS || use.phase() == ItemUse.Phase.FREE && !self.usingItem) {
            if (r.deniedTooLong()) return end(Outcome.STUCK, self, -1, Status.FAILURE);
        }
        Intent it = use.tick(s, r, () -> selector(c, r.purpose), true);
        r.step = use.phase().ordinal();
        AtomResult res = use.result();
        if (res != null) {
            // 按下前前提没了 / 确认步没在吃这一用途的物品 = 进食卡死；按住后原版吃完 = 吃完，停用而没吃完 = 外部中止
            if (use.active() == null || "consumeTimeout".equals(res.reason())) return end(Outcome.STUCK, self, -1, Status.FAILURE);
            return end(res.done() ? Outcome.FINISHED : Outcome.BROKEN, self, -1, Status.SUCCESS);
        }
        if (use.phase() != ItemUse.Phase.HOLD) {
            if (it != null) out.submit(it);
            return Status.RUNNING;
        }
        item = use.active();
        double line = line(c, item);
        int k = (int) Math.floor(line);
        // EATSTOP1212（utility_unify_1211.md）：回血吃停不停归需要层（承诺锁 + suspend）
        if (r.purpose != Purpose.HEAL && !s.steeringOnly && !worth(s, r.purpose, self.useLeft)) {
            out.submit(UseAtom.release(r));
            return end(Outcome.INTERRUPTED, self, k, Status.SUCCESS);
        }
        out.submit(it);
        if (s.steeringOnly || walking()) return Status.RUNNING;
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
        return io.github.noncontextual.playerecho.brain.core.Commitment.eatLine(c.habit, item);
    }

    /** EatInterrupt 的 k（承诺 1 的兵剩余 tick ≤ k 就吃完），定义在 Commitment.eatK */
    static int k(SkillContext c, String item) {
        return io.github.noncontextual.playerecho.brain.core.Commitment.eatK(c.habit, item);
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
