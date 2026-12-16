package io.github.noncontextual.playerecho.brain.core;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * 原子 place（atoms_framework §2 / §3 / §7.3，迁移第 5 步）：往一格放方块。
 * <ul>
 * <li>前提（每 tick）：通用失败记忆 (PLACE, 格) 未到期、身上有可放的方块、目标格可替换（第一次看就不可替换 = 那里本来就有东西）。为假 → PREMISE_LOST。
 *   格里站着别的实体不算前提失败（人可能下一 tick 就走开）：这一 tick 不按，记一次等待。</li>
 * <li>执行：调用方给的按键动作（Survival.place / placeIfAimed / holdPlace，选格、对准、右键都在里面），返回 true = 这一 tick 点了右键。</li>
 * <li>效果：见过空格之后目标格出现方块 → DONE。</li>
 * <li>失败：被实体占着的 tick + 点过右键之后方块还没出现的 tick 累计到 patience → FAILED，写 (PLACE, 格) 到期 now + failTicks，
 *   再调 navFail（寻路那边的失败格，nav.FailMemory.failCell）。外部看门狗判定卡住时调 {@link #fail}，同样两边都写。</li>
 * </ul>
 * 纯数据，不读 Minecraft：世界里的观察由调用方每 tick 装进 {@link View}。一个实例 = 一格的一次放置，结果只回一次。
 */
public final class PlaceAtom {
    /** filled = 目标格此刻有不可替换的方块；hasBlock = 身上有可放的方块；occupied = 有别的实体碰撞箱占着这一格 */
    public record View(boolean filled, boolean hasBlock, boolean occupied, long premise) {
        public View(boolean filled, boolean hasBlock, boolean occupied) {
            this(filled, hasBlock, occupied, 0);
        }
    }

    private final long cell;
    private final int patience, failTicks;
    private final AtomFailMemory mem;
    private final IntConsumer navFail;
    private final AtomResult.Listener listener;
    private boolean seenEmpty, pressed, premised;
    private double retryHalf, retryCost = AtomFailMemory.RETRY_COST;
    private long lastPremise;
    private int waited;
    private AtomResult result;

    /** mem / navFail 可为 null（单测、没注入失败记忆的兵） */
    public PlaceAtom(long cell, int patience, AtomFailMemory mem, int failTicks, IntConsumer navFail, AtomResult.Listener listener) {
        this.cell = cell;
        this.patience = patience;
        this.mem = mem;
        this.failTicks = failTicks;
        this.navFail = navFail;
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    /** 记录口径（backoff_audit_1207 §6.7 a16）：失败按 View.premise 记、failTicks 作半衰期；前提变了立刻可再放 */
    public PlaceAtom premised() {
        premised = true;
        return this;
    }

    /** 同上，重试按调用方的半衰期与代价判（FAILONE1212b：出水按剩余空气，与规划同一口径） */
    public PlaceAtom premised(double half, double cost) {
        retryHalf = half;
        retryCost = cost;
        return premised();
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

    /** 本 tick 的前提：第一个不成立的原因，成立为 null（不含"本来就有方块"，那要看过往 tick） */
    public static String premise(View v, AtomFailMemory mem, long cell, int now) {
        if (mem != null && mem.blocked(AtomFailMemory.Kind.PLACE, cell, now)) return "failedRecently";
        if (!v.hasBlock()) return "noBlock";
        return null;
    }

    /** 一 tick：先看效果，再看前提，成立才调 press。返回 true = 这一 tick 点了右键 */
    public boolean tick(View v, int now, BooleanSupplier press) {
        if (result != null) return false;
        if (v.filled()) {
            end(seenEmpty ? AtomResult.DONE : AtomResult.premiseLost("notReplaceable"));
            return false;
        }
        seenEmpty = true;
        lastPremise = v.premise();
        String why = premised ? (mem != null && mem.blocked(AtomFailMemory.Kind.PLACE, cell, v.premise(), now, retryHalf, retryCost) ? "failedRecently"
                : v.hasBlock() ? null : "noBlock") : premise(v, mem, cell, now);
        if (why != null) {
            end(AtomResult.premiseLost(why));
            return false;
        }
        if (v.occupied() || pressed) {
            if (++waited >= patience) {
                fail(v.occupied() ? "occupied" : "notPlaced", now);
                return false;
            }
            if (v.occupied()) return false;
        }
        boolean clicked = press.getAsBoolean();
        if (clicked) pressed = true;
        return clicked;
    }

    /** 判定失败（自己的耐心到了，或调用方的看门狗）：两边失败记忆都写；已结束则不重复写 */
    public AtomResult fail(String reason, int now) {
        if (result != null) return result;
        if (mem != null && premised) mem.record(AtomFailMemory.Kind.PLACE, cell, lastPremise, now, failTicks);
        else if (mem != null) mem.fail(AtomFailMemory.Kind.PLACE, cell, now + failTicks);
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
        return "PlaceAtom[" + cell + (result == null ? " waited=" + waited : " -> " + result) + "]";
    }
}
