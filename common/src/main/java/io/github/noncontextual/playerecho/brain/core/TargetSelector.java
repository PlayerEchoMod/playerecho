package io.github.noncontextual.playerecho.brain.core;

/** Parameters and telemetry types for target selection. SimpleTargetPolicy owns live state. */
public final class TargetSelector {
    public record Params(double acquireRange, double dropRange, int unseenTicks, int forgetTicks, int considerEvery,
                         double considerMinDelta, double hitRadius, double[] edges, double[] p, double assistRange, double calloutBusyWithin,
                         Dist leaderBonus) {

        /** 带先验的候选的保持半径：assistRange 加同样的滞回 */
        public double assistDrop() {
            return assistRange + (dropRange - acquireRange);
        }
    }

    /**
     * LEADER = 周期检查时最近（按 d − b）的另一名是首领的目标 / 攻击者；CALLOUT = 喊话后亲眼看见的攻击者；
     * XHAIR = 自己的左键落在了另一名敌人身上（准星扫到挡在中间的人，0.6.0）
     */
    public enum Reason { STRUCK, HIT_BY, PERIODIC, CALLOUT, LEADER, XHAIR, CROWD }

    /** 一次换目标考虑：时刻、原因、Δ、是否换了（拟人统计用） */
    public record Decision(long tick, Reason reason, double delta, boolean switched) {}

    static final double FAR_SWITCH = 1.0;
    private TargetSelector() {}

    public static void relocated(AtomFailMemory failures) {
        failures.clear(AtomFailMemory.Kind.TARGET);
    }
}
