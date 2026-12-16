package io.github.noncontextual.playerecho.brain.core;

import java.util.function.IntConsumer;

/**
 * 原子 dig（atoms_framework §2 / §3 / §7.3，迁移第 5 步）：按住左键挖掉一格。
 * <ul>
 * <li>前提（每 tick）：通用失败记忆 (DIG, 格) 未到期、够得着。为假 → PREMISE_LOST。准星在目标方块上也是前提，但转头要几 tick：
 *   对不上不立刻放弃，这一 tick 不按，累计（或连续，见 aimWaitResets）超过 aimPatience → FAILED(notAimed)（S3-1 B2 / B3 原逻辑）。</li>
 * <li>执行：准星对上且左键没被锁（刚关背包，原版要先松一下）→ 返回 true，调用方按住左键；选工具、转头由调用方做（MiningInput.selectTool）。</li>
 * <li>效果：方块消失 → DONE。</li>
 * <li>节奏 / 失败：耐心 = 开挖时预计破坏 tick × 1.5 + 10（{@link #patience}），从第一次按下左键起算（之前的转头、换工具由 aimPatience 管）；
 *   到了还在 → FAILED(notBroken)。
 *   失败写 (DIG, 格) 到期 now + failTicks，再调 navFail（寻路那边的失败边由调用方给）。</li>
 * </ul>
 * 纯数据，不读 Minecraft：观察由调用方每 tick 装进 {@link View}。一个实例 = 一格的一次挖掘，结果只回一次。
 */
public final class DigAtom {
    /** gone = 目标格已经没有方块；reachable = 在原版方块触及内；aimed = 准星射线落在目标方块上；locked = 左键被锁（原版关界面后要松一下） */
    public record View(boolean gone, boolean reachable, boolean aimed, boolean locked) {}

    /** 预计破坏 tick → 耐心 */
    public static int patience(int expectedTicks) {
        return expectedTicks * 3 / 2 + 10;
    }

    private final long cell;
    private final int patience, aimPatience, failTicks;
    private final boolean aimWaitResets;
    private final AtomFailMemory mem;
    private final IntConsumer navFail;
    private final AtomResult.Listener listener;
    private int elapsed = -1, aimWait;
    private AtomResult result;

    /**
     * aimWaitResets：true = 对不上的 tick 要连续才算（按下一次就清零，寻路 MINE 原 mineWait）；false = 累计（脱困挖出原 digOutWait，
     * 左键被锁的 tick 也算）。mem / navFail 可为 null
     */
    public DigAtom(long cell, int patience, int aimPatience, boolean aimWaitResets, AtomFailMemory mem, int failTicks, IntConsumer navFail, AtomResult.Listener listener) {
        this.cell = cell;
        this.patience = patience;
        this.aimPatience = aimPatience;
        this.aimWaitResets = aimWaitResets;
        this.mem = mem;
        this.failTicks = failTicks;
        this.navFail = navFail;
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    public long cell() {
        return cell;
    }

    /** null = 还没结束 */
    public AtomResult result() {
        return result;
    }

    public boolean finished() {
        return result != null;
    }

    public boolean holding(long target) {
        return cell == target && elapsed >= 0 && !finished();
    }

    /** 本 tick 的硬前提：第一个不成立的原因，成立为 null */
    public static String premise(View v, AtomFailMemory mem, long cell, int now) {
        if (mem != null && mem.blocked(AtomFailMemory.Kind.DIG, cell, now)) return "failedRecently";
        if (!v.reachable()) return "outOfReach";
        return null;
    }

    /** 一 tick：返回 true = 这一 tick 按住左键 */
    public boolean tick(View v, int now) {
        if (result != null) return false;
        if (v.gone()) {
            end(AtomResult.DONE);
            return false;
        }
        String why = premise(v, mem, cell, now);
        if (why != null) {
            end(AtomResult.premiseLost(why));
            return false;
        }
        if (elapsed >= 0 && ++elapsed > patience) {
            fail("notBroken", now);
            return false;
        }
        if (v.aimed() && !v.locked()) {
            if (elapsed < 0) elapsed = 0;
            if (aimWaitResets) aimWait = 0;
            return true;
        }
        if (v.locked() && aimWaitResets) {
            aimWait = 0;
            return false;
        }
        if (++aimWait > aimPatience) fail("notAimed", now);
        return false;
    }

    /** 判定失败：两边失败记忆都写；已结束则不重复写 */
    public AtomResult fail(String reason, int now) {
        if (result != null) return result;
        if (mem != null) mem.fail(AtomFailMemory.Kind.DIG, cell, now + failTicks);
        if (navFail != null) navFail.accept(now);
        end(AtomResult.failed(reason));
        return result;
    }

    private void end(AtomResult r) {
        if (result != null) return;
        result = r;
        listener.finished(r);
    }

    @Override
    public String toString() {
        return "DigAtom[" + cell + " " + elapsed + "/" + patience + (result == null ? "" : " -> " + result) + "]";
    }
}
