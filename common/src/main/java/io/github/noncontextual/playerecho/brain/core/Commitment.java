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

    /** 吃到打断线以内的终锁：大于任何需要权重之差 */
    public static final double EAT_FINISH = 10;

    /** 进食打断线（EatInterrupt）：k × commit.eat；k 按物品 id 的路径部分查 eatInterrupt.k.&lt;物品&gt;，没写的按 food */
    public static double eatLine(HabitNumbers h, String item) {
        return eatK(h, item) * of(h, "eat", null);
    }

    public static int eatK(HabitNumbers h, String item) {
        double food = h.required("eatInterrupt.k.food");
        if (item == null) return (int) food;
        int colon = item.indexOf(':');
        return (int) h.num("eatInterrupt.k." + item.substring(colon + 1), food);
    }

    /** 正在吃的这一口的承诺锁（N3 §2.2）：剩余进入打断线就是终锁，否则 commit.eat × 进度系数（开吃一半、吃过一半起满）；没在用物品为 0 */
    public static double eat(Snapshot.SelfView self, HabitNumbers h) {
        if (!self.usingItem) return 0;
        if (self.useLeft <= eatLine(h, self.activeItem)) return EAT_FINISH;
        double half = Math.max(1, (self.useTicks + self.useLeft) / 2.0);
        return of(h, "eat", null) * (0.5 + 0.5 * Math.min(1, self.useTicks / half));
    }
}
