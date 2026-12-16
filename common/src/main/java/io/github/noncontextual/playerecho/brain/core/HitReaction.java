package io.github.noncontextual.playerecho.brain.core;

import java.util.function.DoubleUnaryOperator;
import java.util.function.IntPredicate;

/**
 * 受击换目标（HIT_BY）与准星换目标（XHAIR）的纯逻辑（first_principles_1104 C8'，作者 11-07 P-82）。每兵一份。
 * HIT_BY：受击那一 tick 入锁存，1 + r_judge tick 后送达一次；锤战包空中技能占着时不取（下砸邀约按目标 id 记，空中换目标会作废），落地后照常送达。
 * XHAIR：打中别的敌人那一 tick 按旧 TargetSelector 规则掷一次。
 */
public final class HitReaction {
    private final EventLatch latch = new EventLatch();

    /** attacker 在 tick 打中我；judge = 本次抽到的 r_judge（tick） */
    public void hit(int attacker, long tick, int judge) {
        if (attacker >= 0) latch.post(attacker, tick, 1 + Math.max(0, judge));
    }

    /** 本 tick 送达的攻击者（accept 不放行的到期项作废），没有为 −1；deferred = 锤空中技能占着，留到之后 */
    public int deliver(long tick, boolean deferred, IntPredicate accept) {
        return deferred ? -1 : latch.poll(tick, accept);
    }

    public boolean pending(int attacker) {
        return latch.pending(attacker);
    }

    public void clear() {
        latch.clear();
    }

    /**
     * XHAIR 换过去的概率（旧 TargetSelector.switchProbability 的 B1 规则）：原目标在 hitRadius 外、打中的那名在内 → FAR_SWITCH；
     * 否则查 target.switchByDelta 表，Δ = d(当前) − d(打中的)
     */
    public static double xhairSwitch(double current, double struck, double hitRadius, DoubleUnaryOperator table) {
        if (current > hitRadius && struck <= hitRadius) return TargetSelector.FAR_SWITCH;
        return table.applyAsDouble(current - struck);
    }
}
