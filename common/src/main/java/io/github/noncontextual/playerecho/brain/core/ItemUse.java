package io.github.noncontextual.playerecho.brain.core;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/** COMPOSE1227 */
public final class ItemUse {
    public enum Effect { CONSUME, BLOCK, THROW }

    /** 序号与 Eat 的步骤号一致（FREE 0 / PRESS 1 / CONFIRM 2 / HOLD 3） */
    public enum Phase { FREE, PRESS, CONFIRM, HOLD, WAIT }

    /** 容器守卫（S2-3）对本 tick 右键的处理 */
    public enum Guard { NONE, SNEAK, SNEAK_DEFER }

    private final Effect effect;
    private final String item;
    private final Predicate<String> accepts;
    private final ShotReceipt.Evidence evidence;
    private final int patience;
    private final AtomResult.Listener listener;
    private Phase phase;
    private int waited;
    private ShotReceipt shot;
    private long deadline = Long.MIN_VALUE;
    private String active;
    private boolean guarded;
    private AtomResult result;

    private ItemUse(Effect effect, Phase start, String item, Predicate<String> accepts, ShotReceipt.Evidence evidence, int patience, AtomResult.Listener listener) {
        this.effect = effect;
        this.phase = start;
        this.item = item;
        this.accepts = accepts;
        this.evidence = evidence;
        this.patience = patience;
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    /**
     * 吃 / 喝：handBusy = 开始时手上在用别的物品（先松右键腾手）；accepts = 确认时在用的物品是不是要的那种。
     * 物品选择器（同时是 HOTBAR 的值）在按下那一 tick 由 tick 的 hotbar 参数给出。按下后下一次调用就要在用（patience 1，原 Eat 的确认步）
     */
    public static ItemUse consume(boolean handBusy, Predicate<String> accepts, AtomResult.Listener listener) {
        return new ItemUse(Effect.CONSUME, handBusy ? Phase.FREE : Phase.PRESS, null, accepts, null, 1, listener);
    }

    /** 举副手的盾：按下后 SHIELD_DELAY + 2 次调用内进入格挡 */
    public static ItemUse block(AtomResult.Listener listener) {
        return new ItemUse(Effect.BLOCK, Phase.PRESS, ItemIds.SHIELD, null, null, Arbiter.SHIELD_DELAY + 2, listener);
    }

    /** COMPOSE1227 */
    public static ItemUse toss(String item, ToIntFunction<Snapshot> uses, int patience, AtomResult.Listener listener) {
        return new ItemUse(Effect.THROW, Phase.PRESS, item, null, new ShotReceipt.Evidence(uses, null), patience, listener);
    }

    public static ItemUse toss(ShotReceipt.Evidence evidence, int patience) {
        return new ItemUse(Effect.THROW, Phase.PRESS, evidence.spentItem(), null, evidence, patience, null);
    }

    public static boolean canRestore(Snapshot s, int used, int previous) {
        return used >= 0 && previous >= 0 && previous < s.inv.hotbarItems.length && used != previous
                && s.inv.selected == used && !s.handAssigned() && !s.self.usingItem
                && !s.mace.inventoryBusy && s.inv.cursorEmpty && !s.descend.screenOpen && !s.mainHeld();
    }

    public static boolean active(Snapshot s, int slot, String item) {
        return slot >= 0 && s.inv.selected == slot && s.self.usingItem && item != null && item.equals(s.self.activeItem);
    }

    public static int remaining(Snapshot s, int slot, String item, int ticks) {
        return (int) remaining(s, slot, item, (double) ticks);
    }

    public static double remaining(Snapshot s, int slot, String item, double ticks) {
        return active(s, slot, item) ? Math.max(0, ticks - s.self.useTicks) : ticks;
    }

    public static Intent releaseWhen(Intent it, String item, boolean fire) {
        it.chargedItem = item;
        return it.put(Channel.MOUSE_R, fire ? Button.RELEASE : Button.HOLD);
    }

    public static Intent tapWhen(Intent it, boolean fire) {
        return it.put(Channel.MOUSE_R, fire ? Button.CLICK : Button.RELEASE);
    }

    public static Guard guard(boolean rightFires, boolean openBlock, BooleanSupplier onGuardedBlock, boolean sneaking) {
        if (!rightFires || openBlock || !onGuardedBlock.getAsBoolean()) return Guard.NONE;
        return sneaking ? Guard.SNEAK : Guard.SNEAK_DEFER;
    }

    /** BLOCK 的前提（副手是盾、盾不在冷却），不成立的原因；成立为 null */
    public static boolean raising(Snapshot.SelfView self) {
        return self.usingItem && ItemIds.SHIELD.equals(self.activeItem);
    }

    public static boolean blocking(Snapshot.SelfView self) {
        return raising(self) && self.useTicks >= Arbiter.SHIELD_DELAY;
    }

    public static int shieldSlot(Snapshot s) {
        if (s.self.itemCooldowns.containsKey(ItemIds.SHIELD)) return Integer.MIN_VALUE;
        if (ItemIds.SHIELD.equals(s.inv.offhand) && s.inv.shieldHand != Integer.MIN_VALUE) return -1;
        int slot = s.inv.slotOf(ItemIds.SHIELD);
        return slot >= 0 && slot < s.inv.hotbarItems.length ? slot : Integer.MIN_VALUE;
    }

    public static Intent offhandShield(Snapshot s, IntentOwner owner) {
        var it = UseAtom.hold(owner);
        return s.inv.shieldHand >= 0 ? it.select(s.inv.shieldHand) : it.keepSelection();
    }

    public static String blockPremise(Snapshot s) {
        if (!ItemIds.SHIELD.equals(s.inv.offhand)) return "noShield";
        if (s.inv.shieldHand == Integer.MIN_VALUE) return "mainHand";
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
        else if (phase == Phase.WAIT && result == null) end(AtomResult.premiseLost("denied"));
    }

    public long sentAt() { return shot == null ? Long.MIN_VALUE : shot.sentAt(); }

    public boolean thrown(Snapshot s) {
        if (shot == null) return false;
        return result == null ? shot.observe(s) == ShotReceipt.State.FIRED : result.done();
    }

    /**
     * 本 tick 的申请；null = 本 tick 不按（在等效果，或已结束）。hotbar = 按下那一 tick 放进 HOTBAR 的值（null = 不切格，如副手盾）；
     * CONSUME 时它也是物品选择器。trigger = THROW 此刻可以扔（调用方的对准 / 站稳条件），其他种类忽略
     */
    public Intent tick(Snapshot s, IntentOwner owner, Supplier<?> hotbar, boolean trigger) {
        guarded = s.self.crosshairInteractive;
        if (result != null && effect != Effect.BLOCK) return null;
        if (phase == Phase.FREE && s.self.activeConsumable && s.self.ate == null && accepts.test(s.self.activeItem)) phase = Phase.CONFIRM;
        if (phase == Phase.FREE) {
            if (deadline == Long.MIN_VALUE) deadline = s.tick + Arbiter.SHIELD_HOLD_MAX + 1;
            if (s.self.usingItem && s.tick > deadline) {
                end(AtomResult.failed("releaseTimeout"));
                return null;
            }
            if (s.self.usingItem) return UseAtom.release(owner);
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
                return UseAtom.hold(owner).select(s.inv.selected);
            }
            String why = blockPremise(s);
            if (why != null) {
                end(AtomResult.premiseLost(why));
                return null;
            }
            if (result == null) {
                if (blocking(s.self)) end(AtomResult.DONE);
                else if (++waited > patience) end(AtomResult.failed("notBlocking"));
            }
            return offhandShield(s, owner);
        }
        switch (shot.observe(s)) {
            case FIRED -> end(AtomResult.DONE);
            case DENIED -> end(AtomResult.premiseLost("denied"));
            case EXPIRED -> end(AtomResult.failed("noThrow"));
            case PENDING -> {}
        }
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
        if (effect == Effect.THROW && trigger) {
            phase = Phase.WAIT;
            var input = UseAtom.click(owner).hotbar(v);
            shot = evidence.request(s, input, Math.min(patience, AtomResult.REPORT_TICKS));
            return input;
        }
        Intent it = (effect == Effect.THROW ? UseAtom.release(owner) : UseAtom.hold(owner)).hotbar(v);
        waited = 0;
        if (effect == Effect.CONSUME) phase = Phase.CONFIRM;
        else if (effect == Effect.BLOCK) {
            phase = Phase.HOLD;
            if (v == null) return offhandShield(s, owner);
        }
        return it;
    }

    String premise(Snapshot s, String sel) {
        if (effect == Effect.BLOCK) return blockPremise(s);
        return available(s, sel, effect == Effect.CONSUME);
    }

    public static String consumePremise(Snapshot s, String selector) {
        return available(s, selector, true);
    }

    private static String available(Snapshot s, String selector, boolean food) {
        int slot = s.inv.slotOf(selector);
        if (slot < 0 || slot >= s.inv.hotbarItems.length) return "noItem";
        String id = s.inv.hotbarItems[slot];
        if (id != null && s.self.itemCooldowns.containsKey(id)) return "cooldown";
        if (food && s.self.hp >= s.self.maxHp && s.self.food >= 20 && !alwaysEdible(selector) && !alwaysEdible(id)) return "notNeeded";
        return null;
    }

    public static boolean consuming(Snapshot s, String selector) {
        int slot = s.inv.slotOf(selector);
        if (!s.self.usingItem || slot < 0 || slot != s.inv.selected || slot >= s.inv.hotbarItems.length) return false;
        String item = s.inv.hotbarItems[slot];
        return s.self.activeConsumable && active(s, slot, item);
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
        return "ItemUse[" + effect + " " + phase + (result == null ? "" : " -> " + result) + "]";
    }
}
