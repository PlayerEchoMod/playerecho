package io.github.noncontextual.playerecho.brain.core;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * 原子 use（atoms_framework §2 / §3，迁移第 2 步）：右键用物品——吃 / 喝（CONSUME）、举盾（BLOCK）、投掷（THROW）。放块属第 5 步，不在这里。
 * <ul>
 * <li>通道：HOTBAR（要切格时）+ MOUSE_R（CONSUME / BLOCK = HOLD，THROW = CLICK）。容器守卫（S2-3）的潜行由输入层按 {@link #guard} 执行，
 *   不进本原子的申请捆：同一技能的移动捆常带 SNEAK=false（SplashInvisibility），捆进来会让仲裁整捆拒掉，改变现有行为。</li>
 * <li>前提（按下前每 tick 判；BLOCK 按住期间也判）：物品在快捷栏 / 副手、物品不在冷却、CONSUME 还要"需要吃"（没满血或没满饥饿，或金苹果这种
 *   原版随时可吃的）。为假 → PREMISE_LOST。准星在受守卫方块上不是前提失败，只记 {@link #guarded()}，由输入层同 tick 补潜行。</li>
 * <li>节奏：CONSUME 先腾手（手上在用别的物品就只松右键）→ 按下（选格 + 右键一捆）→ 确认 → 按住；THROW 每 tick 交选格，调用方说可以扔
 *   （trigger）的那一 tick 单击；BLOCK 每 tick 按住。档位节奏暂由调用方决定（现有技能各自的时序原样保留）。</li>
 * <li>效果：CONSUME = 按下后 patience 次调用内在用（activeConsumable 且是调用方要的物品），之后原版吃完这一件（快照 ate = USED 统计 +1，
 *   即数量减少）→ DONE；停用而没吃完 → FAILED(broken)。BLOCK = 举着盾满 blockDelay（进入格挡）→ DONE，之后照按到调用方不再要。
 *   THROW = 调用方给的使用计数（原版 USED 统计）上升 → DONE。</li>
 * <li>失败：patience 次调用内没有效果 → FAILED(原因)。TODO(B0)：写入通用失败记忆（原子, 目标）；现只有寻路的 nav.FailMemory，没有通用接口。</li>
 * </ul>
 * 提交方每 tick 调一次 {@link #tick}，返回值非 null 就提交；返回的申请可再加本捆需要的其他通道（如投掷时的 LOOK）与仲裁标志。
 */
public final class UseAtom {
    public enum Effect { CONSUME, BLOCK, THROW }

    /** 序号与 Eat 的步骤号一致（FREE 0 / PRESS 1 / CONFIRM 2 / HOLD 3） */
    public enum Phase { FREE, PRESS, CONFIRM, HOLD, WAIT }

    /** 容器守卫（S2-3）对本 tick 右键的处理 */
    public enum Guard { NONE, SNEAK, SNEAK_DEFER }

    private final Effect effect;
    private final String item;
    private final Predicate<String> accepts;
    private final ToIntFunction<Snapshot> uses;
    private final int patience;
    private final AtomResult.Listener listener;
    private Phase phase;
    private int waited, usesBefore;
    private long deadline = Long.MIN_VALUE;
    private String active;
    private boolean guarded;
    private AtomResult result;

    private UseAtom(Effect effect, Phase start, String item, Predicate<String> accepts, ToIntFunction<Snapshot> uses, int patience, AtomResult.Listener listener) {
        this.effect = effect;
        this.phase = start;
        this.item = item;
        this.accepts = accepts;
        this.uses = uses;
        this.patience = patience;
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    /**
     * 吃 / 喝：handBusy = 开始时手上在用别的物品（先松右键腾手）；accepts = 确认时在用的物品是不是要的那种。
     * 物品选择器（同时是 HOTBAR 的值）在按下那一 tick 由 tick 的 hotbar 参数给出。按下后下一次调用就要在用（patience 1，原 Eat 的确认步）
     */
    public static UseAtom consume(boolean handBusy, Predicate<String> accepts, AtomResult.Listener listener) {
        return new UseAtom(Effect.CONSUME, handBusy ? Phase.FREE : Phase.PRESS, null, accepts, null, 1, listener);
    }

    /** 举副手的盾：按下后 SHIELD_DELAY + 2 次调用内进入格挡 */
    public static UseAtom block(AtomResult.Listener listener) {
        return new UseAtom(Effect.BLOCK, Phase.PRESS, ItemIds.SHIELD, null, null, Arbiter.SHIELD_DELAY + 2, listener);
    }

    /** 投掷 item（快捷栏选择器）：单击后 patience 次调用内 uses（原版 USED 统计）上升 */
    public static UseAtom toss(String item, ToIntFunction<Snapshot> uses, int patience, AtomResult.Listener listener) {
        return new UseAtom(Effect.THROW, Phase.PRESS, item, null, uses, patience, listener);
    }

    /** 松右键（腾手、主动放下、放盾） */
    public static Intent release(IntentOwner owner) {
        return Intent.of(owner).put(Channel.MOUSE_R, Button.RELEASE);
    }

    /** 松右键并同捆切回 hotbar（投掷后切回原格） */
    public static Intent release(IntentOwner owner, Object hotbar) {
        return release(owner).put(Channel.HOTBAR, hotbar);
    }

    /**
     * 容器守卫（first_principles_1104 S2-3，A12）的规则，输入层每 tick HEAD 调：这一 tick 会发出右键（rightFires）、本意不是开这个方块
     * （openBlock）、准星落在受守卫方块上 → 按住潜行（原版潜行右键跳过方块交互，物品照用）；潜行要等移动包到服务端才算数，还没在潜行就把右键推迟一 tick。
     * onGuardedBlock 只在前两条成立时才求值（它要射线与读方块）
     */
    public static Guard guard(boolean rightFires, boolean openBlock, BooleanSupplier onGuardedBlock, boolean sneaking) {
        if (!rightFires || openBlock || !onGuardedBlock.getAsBoolean()) return Guard.NONE;
        return sneaking ? Guard.SNEAK : Guard.SNEAK_DEFER;
    }

    /** BLOCK 的前提（副手是盾、盾不在冷却），不成立的原因；成立为 null */
    public static String blockPremise(Snapshot s) {
        if (!ItemIds.SHIELD.equals(s.inv.offhand)) return "noShield";
        if (s.self.itemCooldowns.containsKey(ItemIds.SHIELD)) return "cooldown";
        return null;
    }

    public Phase phase() {
        return phase;
    }

    /** CONSUME 确认后在用的物品 id */
    public String active() {
        return active;
    }

    /** 上一次 tick 时准星落在受守卫方块上（输入层会给这次右键补潜行） */
    public boolean guarded() {
        return guarded;
    }

    /** null = 还没结束 */
    public AtomResult result() {
        return result;
    }

    public boolean finished() {
        return result != null;
    }

    /** 按下捆被仲裁拒了（CONFIRM 退回 PRESS，下一 tick 原样重按） */
    public void denied() {
        if (phase == Phase.CONFIRM) phase = Phase.PRESS;
    }

    /**
     * 本 tick 的申请；null = 本 tick 不按（在等效果，或已结束）。hotbar = 按下那一 tick 放进 HOTBAR 的值（null = 不切格，如副手盾）；
     * CONSUME 时它也是物品选择器。trigger = THROW 此刻可以扔（调用方的对准 / 站稳条件），其他种类忽略
     */
    public Intent tick(Snapshot s, IntentOwner owner, Supplier<?> hotbar, boolean trigger) {
        guarded = s.self.crosshairInteractive;
        if (result != null && effect != Effect.BLOCK) return null;
        if (phase == Phase.FREE) {
            if (deadline == Long.MIN_VALUE) deadline = s.tick + Arbiter.SHIELD_HOLD_MAX + 1;
            if (s.self.usingItem && s.tick > deadline) {
                end(AtomResult.failed("releaseTimeout"));
                return null;
            }
            if (s.self.usingItem) return release(owner);
            phase = Phase.PRESS;
        }
        if (phase == Phase.PRESS) return press(s, owner, hotbar, trigger);
        if (phase == Phase.CONFIRM) {
            if (!s.self.activeConsumable || !accepts.test(s.self.activeItem)) {
                if (++waited >= patience) end(AtomResult.failed("notStarted"));
                return null;
            }
            active = s.self.activeItem;
            // 只在确认开吃时取一次剩余时长，状态停滞不能一直延长快捷栏占用。
            deadline = s.tick + (s.self.useLeft > 0 ? s.self.useLeft : HealingFood.EAT_TICKS) + 1;
            phase = Phase.HOLD;
            waited = 0;
        }
        if (phase == Phase.HOLD) {
            if (effect == Effect.CONSUME) {
                // USEDONE1212（utility_unify_1211.md）：吃完以 ate 为准；按住右键时原版同 tick 接着开下一口，快照看不到停用
                if (active.equals(s.self.ate) || !s.self.activeConsumable || !active.equals(s.self.activeItem)) {
                    end(active.equals(s.self.ate) ? AtomResult.DONE : AtomResult.failed("broken"));
                    return null;
                }
                if (s.tick > deadline) {
                    end(AtomResult.failed("consumeTimeout"));
                    return null;
                }
                // 选格跟着右键一起申请：进食在仲裁里持有快捷栏到吃完（AC-HOTBAR-1）
                return Intent.of(owner).put(Channel.HOTBAR, new HotbarSlot(s.inv.selected)).put(Channel.MOUSE_R, Button.HOLD);
            }
            String why = blockPremise(s);
            if (why != null) {
                end(AtomResult.premiseLost(why));
                return null;
            }
            if (result == null) {
                if (s.self.usingItem && ItemIds.SHIELD.equals(s.self.activeItem) && s.self.useTicks >= Arbiter.SHIELD_DELAY) end(AtomResult.DONE);
                else if (++waited > patience) end(AtomResult.failed("notBlocking"));
            }
            return Intent.of(owner).put(Channel.MOUSE_R, Button.HOLD);
        }
        // WAIT（THROW 已单击）
        if (uses.applyAsInt(s) > usesBefore) end(AtomResult.DONE);
        else if (++waited >= patience) end(AtomResult.failed("noThrow"));
        return null;
    }

    private Intent press(Snapshot s, IntentOwner owner, Supplier<?> hotbar, boolean trigger) {
        Object v = hotbar == null ? null : hotbar.get();
        String why = premise(s, effect == Effect.CONSUME && v instanceof String sel ? sel : item);
        if (why != null) {
            end(AtomResult.premiseLost(why));
            return null;
        }
        // SHORT1211 §3
        if (effect == Effect.THROW && v instanceof HotbarSlot h && !h.lock()) v = HotbarSlot.locked(h.slot());
        Intent it = Intent.of(owner);
        if (v != null) it.put(Channel.HOTBAR, v);
        waited = 0;
        switch (effect) {
            case CONSUME -> {
                phase = Phase.CONFIRM;
                it.put(Channel.MOUSE_R, Button.HOLD);
            }
            case BLOCK -> {
                phase = Phase.HOLD;
                if (v == null && s.inv.shieldHand >= 0) it.put(Channel.HOTBAR, new HotbarSlot(s.inv.shieldHand));
                it.put(Channel.MOUSE_R, Button.HOLD);
            }
            case THROW -> {
                it.put(Channel.MOUSE_R, trigger ? Button.CLICK : Button.RELEASE);
                if (trigger) {
                    phase = Phase.WAIT;
                    usesBefore = uses.applyAsInt(s);
                }
            }
        }
        return it;
    }

    /** 按下前的前提：第一个不成立的原因，成立为 null */
    String premise(Snapshot s, String sel) {
        if (effect == Effect.BLOCK) return blockPremise(s);
        int slot = s.inv.slotOf(sel);
        if (slot < 0) return "noItem";
        String id = s.inv.hotbarItems[slot];
        if (id != null && s.self.itemCooldowns.containsKey(id)) return "cooldown";
        if (effect == Effect.CONSUME && s.self.hp >= s.self.maxHp && s.self.food >= 20 && !alwaysEdible(sel) && !alwaysEdible(id)) return "notNeeded";
        return null;
    }

    /** 原版不饿也能吃的（金苹果两种；选择器 #heal / #heal.enchanted 只含它们） */
    static boolean alwaysEdible(String item) {
        return item != null && (item.startsWith(ItemIds.HEAL) || ItemIds.GOLDEN_APPLE.equals(item) || ItemIds.ENCHANTED_APPLE.equals(item));
    }

    private void end(AtomResult r) {
        if (result != null) return;
        result = r;
        listener.finished(r);
    }

    @Override
    public String toString() {
        return "UseAtom[" + effect + " " + phase + (result == null ? "" : " -> " + result) + "]";
    }
}
