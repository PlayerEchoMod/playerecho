package io.github.noncontextual.playerecho.brain.core;

/**
 * 一格里能用左键打人的那件，数都来自原版组件，物品堆换了才重读（穿刺、蓄力冲刺的武器不在这里，见 WeaponProfile）。
 * slot = 主背包下标 0–35；damage 含锋利；cooldown = 蓄满几 tick；disable = 打在盾上让盾冷却几 tick，0 = 破不了
 */
public record MeleeArm(int slot, String cls, String id, double damage, double cooldown, int breach, int disable) {
    /** 蓄满一下打掉它多少血；没有目标按没穿甲算 */
    public double hit(Snapshot.EnemyView t) {
        return t == null ? damage : t.meleeTaken(damage, breach);
    }

    public double rate(Snapshot.EnemyView t) {
        return hit(t) / cooldown;
    }

    /** main = 快捷栏里这一刻最划算的；best = 整个背包里每 tick 打得最疼的；breaker = 值得专门换过去破盾的。没有为 null */
    public record Choice(MeleeArm main, MeleeArm best, MeleeArm breaker, double opening) {}
}
