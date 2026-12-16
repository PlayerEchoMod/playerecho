package io.github.noncontextual.playerecho.brain.skill.melee;

/**
 * 一名兵的"下一击定在哪"（每兵一份，宿主分给它的近战出手技能共用）：出手技能定下本次出手的 k（距上次挥手第几 tick 出手）时写进来，
 * 疾跑重置档 3 的"下一击之前重疾跑"按它截（tier_table_mapping 协调者裁决 #2，第 6 步审计 #4：截线绑在真正的下一击上，不另抽一次）
 */
public final class NextHit {
    /** 下一击的 k；没有为 −1 */
    long k = -1;
    /** 写入的 tick */
    long at = Long.MIN_VALUE;

    void set(long k, long tick) {
        this.k = k;
        this.at = tick;
    }

    public long k() {
        return k;
    }
}
