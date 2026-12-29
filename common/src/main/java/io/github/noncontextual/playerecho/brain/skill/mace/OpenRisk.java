package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/**
 * 站着做一件事 T tick 的近身代价：r = 窗口内目标进触及且冷却已好的概率估计，只读快照；不是门（C1）。弓用它（hotbar_lru_1207 §8）
 */
public final class OpenRisk {
    private OpenRisk() {}

    /** 站着挨打的厌恶系数 a：习惯 × 按 tier.base 的档系数 */
    public static double aversion(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return h.required("windSmash.interruptAversion") * h.num("windSmash.tier." + (int) Math.round(h.num("tier.base", 1)), 1);
    }

    public static double risk(Snapshot s, double window, double selfClosing) {
        return BurstThreat.openRisk(s, window, selfClosing, Primitives.HURT_TICKS);
    }
}
