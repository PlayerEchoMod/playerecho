package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;

import java.util.Objects;

/**
 * invTxn 原子的执行器（first_principles_1104 S2-6，atoms_framework §2）。纯逻辑，Minecraft 一侧由 {@link Hands} 落到 BotInput。
 * <ul>
 * <li>节奏：步 = 开、各点击、关；相邻两步之间隔 gap tick（每兵 inv.stepGap，档 3 = 0 → 整个事务在一 tick 里做完）。
 *     定长事务（InvTxn.ticks() &gt; 0，取物原子 Fetch）不看 gap：第 j 步落在开那一 tick 之后 ⌊j·(ticks − 1) / (步数 − 1)⌋ tick，整笔 ticks tick 做完。</li>
 * <li>容器（潜影盒、末影箱）另有节奏 {@link Pace}：打开后先看清、一下一下点、点完再关，各用各的间隔（每兵 inv.container）。</li>
 * <li>前提（每步之前查）：开之前菜单可开（PLAYER：没有别的菜单、光标空；CONTAINER：本 tick 刚打开的自有容器）；开之后菜单与 syncId
 *     没变；SWAP / shift 点之前光标空（原版客户端光标拿着东西不发这两种点击）；带来源复核的（InvTxn.expect，R6-9）第一下点击之前来源格还是提交时那种东西。
 *     不成立 → 关、PREMISE_LOST。</li>
 * <li>效果：每次点击后被点的格内容必须真的变了，否则关、FAILED；关之前光标必须为空，否则关（原版把光标物品放回 / 丢出）、FAILED。
 *     例外：非第一下的 PICKUP 遇到光标空、格也空（"点回原格放回被挤下来的东西"而什么也没挤下来）不点、不算失败。</li>
 * <li>占用：提交方每个决策 tick 重交同一事务；还没开始的事务上一 tick 没重交就作废，进行中的连续 STALE tick 没重交按放弃处理。</li>
 * </ul>
 */
public final class InvTxnRunner {
    /** 进行中的事务允许多久没被重交（LOD 不决策的 tick 不算放弃） */
    static final int STALE = 3;

    /** 输入层一侧的手 */
    public interface Hands {
        /** 当前菜单是玩家背包（PlayerScreenHandler） */
        boolean playerMenu();

        /** 当前菜单的 syncId */
        int menuId();

        /** 当前菜单是本 tick 刚由方块右键打开、属于提交方的容器 */
        boolean freshOwnedContainer();

        boolean cursorEmpty();

        boolean validSlot(int slot);

        boolean slotEmpty(int slot);

        /** 格子内容的可比较快照（equals = 内容相同） */
        Object slot(int slot);

        /** 格里是不是 kind 这种东西（InvTxn.expect 的执行时复核，mainKinds 口径）；不认种类的手一律算是 */
        default boolean holds(int slot, String kind) {
            return true;
        }

        /** 执行时才定格号的点击（SHULKER_TAKE、CONTAINER_DEPOSIT）：返回要点的格，-1 = 没有可点的 */
        int resolve(InvOp op);

        /** 按 E 打开玩家背包 */
        void openPlayer();

        void click(InvOp op, int slot);

        default boolean canReturn(int source, int hot) { return true; }

        default void swapped(InvTxn.Work work, int source, int hot) {}

        void close();
    }

    /** 本 tick 执行的结果，给输入层决定界面阶段 */
    public record Tick(boolean ran, boolean opened, boolean closed, boolean openAtEnd) {
        public static final Tick NONE = new Tick(false, false, false, false);
    }

    /** 一笔事务的节奏（tick）：打开到第一下点击、两下点击之间、最后一下点击到关 */
    public record Pace(int look, int click, int leave) {
        public static Pace even(int gap) {
            return new Pace(gap, gap, gap);
        }
    }

    private InvTxn txn;
    private boolean started;
    private int index, menuId;
    private long nextAt, openedAt, lastGranted = Long.MIN_VALUE / 2;

    /** 决策侧这一 tick 把事务交给（或重交给）输入层。忙着另一个未完成的事务时，新的直接 PREMISE_LOST("busy") */
    public void grant(InvTxn t, long now) {
        if (t == null || t.finished()) return;
        if (txn != null && txn != t) {
            if (!txn.finished()) {
                t.finish(AtomResult.premiseLost("busy"));
                return;
            }
            txn = null;
        }
        if (txn == null) {
            txn = t;
            started = false;
            index = 0;
        }
        lastGranted = now;
    }

    public InvTxn current() {
        return txn;
    }

    /** 有事务在等或在做 */
    public boolean busy() {
        return txn != null && !txn.finished();
    }

    /** 已经打开、还没关（stepGap &gt; 0 时跨 tick） */
    public boolean open() {
        return busy() && started;
    }

    /** 原生关闭已归还游标：仅释放被关闭的半笔，不执行 / 重放点击，也不把它当成功。 */
    public boolean observeClosed(boolean screenClosed, boolean playerMenu, boolean cursorEmpty) {
        if (!screenClosed || !playerMenu || !cursorEmpty || !open()) return false;
        end(AtomResult.premiseLost("menuClosed"));
        return true;
    }

    /** 等着执行的是这种菜单的事务 */
    public boolean pending(InvTxn.Menu menu) {
        return busy() && txn.menu() == menu;
    }

    /** 提交方放弃（关背包）：开着就关 */
    public void abort(Hands h, AtomResult why) {
        if (!busy()) return;
        if (started) h.close();
        end(why);
    }

    /** 输入层每 tick 在该菜单种类的执行点调用一次 */
    public Tick step(Hands h, long now, int gap) {
        return step(h, now, Pace.even(Math.max(0, gap)));
    }

    public Tick step(Hands h, long now, Pace gap) {
        if (txn != null && txn.finished()) txn = null;
        if (txn == null) return Tick.NONE;
        boolean opened = false;
        if (!started) {
            if (lastGranted < now - 1) {
                end(AtomResult.premiseLost("released"));
                return Tick.NONE;
            }
            if (txn.menu() == InvTxn.Menu.PLAYER) {
                if (!h.playerMenu()) return fail(h, false, false, AtomResult.premiseLost("otherMenu"));
                if (!h.cursorEmpty()) return fail(h, false, false, AtomResult.premiseLost("cursor"));
                h.openPlayer();
                opened = true;
            } else if (!h.freshOwnedContainer()) {
                return fail(h, false, false, AtomResult.failed("noMenu"));
            }
            started = true;
            menuId = h.menuId();
            index = 0;
            openedAt = now;
            nextAt = next(now, gap);
        } else if (now - lastGranted > STALE) {
            return fail(h, true, false, AtomResult.premiseLost("released"));
        }
        while (now >= nextAt) {
            if (!sameMenu(h)) return fail(h, true, opened, AtomResult.premiseLost("menuChanged"));
            if (index < txn.clicks().size()) {
                if (index == 0 && txn.expectSlot() >= 0 && !h.holds(txn.expectSlot(), txn.expectKind()))
                    return fail(h, true, opened, AtomResult.premiseLost("source " + txn.expectSlot()));
                InvOp op = txn.clicks().get(index++);
                int slot = op.kind() == InvOp.Kind.SHULKER_TAKE || op.kind() == InvOp.Kind.CONTAINER_DEPOSIT ? h.resolve(op) : op.slot();
                if (slot >= 0) {
                    if (!h.validSlot(slot)) return fail(h, true, opened, AtomResult.premiseLost("slot " + slot));
                    if ((op.kind() == InvOp.Kind.PLAYER_SWAP || op.kind() == InvOp.Kind.QUICK_MOVE
                            || op.kind() == InvOp.Kind.SHULKER_QUICK_MOVE || op.kind() == InvOp.Kind.SHULKER_TAKE || op.kind() == InvOp.Kind.CONTAINER_DEPOSIT)
                            && !h.cursorEmpty()) return fail(h, true, opened, AtomResult.premiseLost("cursor"));
                    // 放回被挤下来的东西那一下：前面已经换过、光标空着、格也空着 = 没东西要放回，真人不点
                    if (op.kind() == InvOp.Kind.PICKUP && index > 1 && h.cursorEmpty() && h.slotEmpty(slot)) {
                        nextAt = next(now, gap);
                        continue;
                    }
                    if (txn.work() == InvTxn.Work.RETURN && !h.canReturn(slot, op.argument()))
                        return fail(h, true, opened, AtomResult.premiseLost("work slot"));
                    Object before = h.slot(slot);
                    h.click(op, slot);
                    if (Objects.equals(before, h.slot(slot))) return fail(h, true, opened, AtomResult.failed("noEffect " + slot));
                    if (op.kind() == InvOp.Kind.PLAYER_SWAP && op.argument() >= 0 && op.argument() < 9)
                        h.swapped(txn.work(), slot, op.argument());
                    if (txn.menu() == InvTxn.Menu.PLAYER && slot >= 36 && slot < 45)
                        h.swapped(InvTxn.Work.NONE, slot, slot - 36);
                }
                nextAt = next(now, gap);
                continue;
            }
            boolean clean = h.cursorEmpty();
            h.close();
            end(clean ? AtomResult.DONE : AtomResult.failed("cursorNotEmpty"));
            return new Tick(true, opened, true, false);
        }
        return new Tick(true, opened, false, true);
    }

    /**
     * 下一步的 tick：按节奏是 now + 这一步前的间隔；定长事务是开那一 tick + ⌊j·(ticks − 1) / (步数 − 1)⌋（j = 下一步的序号：开 0、第 i 下点击 i、关 = 点击数 + 1），
     * 与 now 取大（同 tick 做完的几步不往回排）
     */
    private long next(long now, Pace gap) {
        int t = txn.ticks();
        if (t <= 0) return now + (index == 0 ? gap.look() : index < txn.clicks().size() ? gap.click() : gap.leave());
        int steps = txn.clicks().size() + 2, j = index + 1;
        return Math.max(now, openedAt + (long) j * (t - 1) / (steps - 1));
    }

    private boolean sameMenu(Hands h) {
        return h.menuId() == menuId && h.playerMenu() == (txn.menu() == InvTxn.Menu.PLAYER);
    }

    private Tick fail(Hands h, boolean close, boolean opened, AtomResult why) {
        if (close) h.close();
        end(why);
        return close ? new Tick(true, opened, true, false) : Tick.NONE;
    }

    private void end(AtomResult r) {
        InvTxn t = txn;
        txn = null;
        started = false;
        t.finish(r);
    }
}
