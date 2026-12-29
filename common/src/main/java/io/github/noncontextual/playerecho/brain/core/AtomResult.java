package io.github.noncontextual.playerecho.brain.core;

/**
 * 原子结束时回给提交技能的结果（docs/design/atoms_framework.md §2）：DONE = 效果已在世界里确认；FAILED = 做了但效果没出现；
 * PREMISE_LOST = 前提不成立，原子放弃。invTxn 是第一个用它的原子，use / step / attack 照同一形状。
 */
public record AtomResult(Kind kind, String reason) {
    public static final int REPORT_TICKS = 2;
    public enum Kind { DONE, FAILED, PREMISE_LOST, UNCONFIRMED }

    public static final AtomResult UNCONFIRMED = new AtomResult(Kind.UNCONFIRMED, "unconfirmed");

    public static final AtomResult DONE = new AtomResult(Kind.DONE, "");

    public static AtomResult failed(String reason) {
        return new AtomResult(Kind.FAILED, reason);
    }

    public static AtomResult premiseLost(String reason) {
        return new AtomResult(Kind.PREMISE_LOST, reason);
    }

    public boolean done() {
        return kind == Kind.DONE;
    }

    /** 提交方的回调；结果只回一次 */
    public interface Listener {
        void finished(AtomResult result);

        Listener NONE = r -> {};
    }
}
