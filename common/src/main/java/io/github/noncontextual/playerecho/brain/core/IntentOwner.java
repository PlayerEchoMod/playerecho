package io.github.noncontextual.playerecho.brain.core;

/** 提出 Intent 的一方（技能运行实例）。仲裁器只通过这个接口回调，不读技能内部状态 */
public interface IntentOwner {
    long NO_PLAN = Long.MIN_VALUE;

    default String inputName() { return toString(); }
    default boolean combatMovement() { return false; }

    Band band();

    default int subPriority() {
        return 0;
    }

    /** 同 band、同 subPriority 时的固定顺序，小的优先 */
    int regOrder();

    /** 整捆被拒：步骤不前进 */
    void denied(Intent intent);

    /**
     * 下一次攻击的确定 tick（绝对服务端 tick）；只有由自身确定性时钟算出时才返回，否则 NO_PLAN。
     * 仲裁器据此在 T−1 松右键、T−5..T 拒绝新的举盾（§5.5）。
     */
    default long plannedAttackTick() {
        return NO_PLAN;
    }
}
