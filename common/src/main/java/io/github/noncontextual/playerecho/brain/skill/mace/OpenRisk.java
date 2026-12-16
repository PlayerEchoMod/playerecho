package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * BILI1207 B1″（docs/design/bili_1207.md）：起跳宏（风弹锤三型、pearlWind 两型、激流（riptide_1207 A1））开场到离地要站着暴露 T tick，选择时效用 × max(0, 1 − r · a)。
 * r = 窗口内目标进触及且冷却已好的概率估计，只读快照；不是门（C1）。弓的近身代价同用 risk / aversion（hotbar_lru_1207 §8）
 */
public final class OpenRisk {
    private OpenRisk() {}

    /** 选择权重乘子；别的招为 1 */
    static double keep(String key, SkillContext c) {
        for (MaceAir.Lift l : MaceAir.Lift.values()) if (l.key.equals(key)) return keep(l, c);
        return 1;
    }

    static double keep(MaceAir.Lift l, SkillContext c) {
        int window = switch (l) {
            case WIND_HEIGHT, WIND_APPROACH, WIND_MOVING -> Primitives.WIND_LIFT_EXPOSE;
            case PEARL, PEARL_ANGLED -> Primitives.PEARL_LIFT_EXPOSE;
            case RIPTIDE -> RiptideLift.exposure(c.snap);
            // wemmbu_1207 §6：走去起飞格的 tick
            case ELYTRA -> ElytraFlight.siteExposure(c.snap, c.habit);
            default -> 0;
        };
        if (window == 0) return 1;
        double a = aversion(c.habit);
        // HEIGHT 原地型助跑时自己朝对手跑（实测窗口已含助跑的 tick，这里只补接近速度）
        double self = l == MaceAir.Lift.WIND_HEIGHT ? c.habit.required("windJump.runUp") / Primitives.SPRINT : 0;
        return Math.max(0, 1 - risk(c.snap, window, self) * a);
    }

    /** 站着挨打的厌恶系数 a：习惯 × 按 tier.base 的档系数 */
    public static double aversion(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return h.required("windSmash.interruptAversion") * h.num("windSmash.tier." + (int) Math.round(h.num("tier.base", 1)), 1);
    }

    public static double risk(Snapshot s, double window, double selfClosing) {
        return BurstThreat.openRisk(s, window, selfClosing, Primitives.HURT_TICKS);
    }
}
