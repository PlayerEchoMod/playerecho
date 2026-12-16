package io.github.noncontextual.playerecho.brain.core;


/**
 * 承诺锁的强度（brain_model §3，N3 §2.2）：每兵习惯 commit.&lt;技能&gt; × 熟练度（tier.&lt;基本功&gt; / 3，截在 [0, 1]）。
 * 需要层切换时新需要要多超出这么多；技能自己按进度乘系数（如进食过半才满）
 */
public final class Commitment {
    private Commitment() {}

    /** tierKey = null：这门手艺没有档键（tierKeys 里没有），熟练度系数取 1 */
    public static double of(HabitNumbers h, String skill, String tierKey) {
        if (h == null) return 0;
        double base = Math.max(0, h.num("commit." + skill, 0));
        if (tierKey == null) return base;
        return base * Math.max(0, Math.min(1, h.num("tier." + tierKey, 3) / 3));
    }
}
