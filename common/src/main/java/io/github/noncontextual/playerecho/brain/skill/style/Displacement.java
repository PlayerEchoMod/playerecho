package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/**
 * 统一位移效用模型：所有位移/拉开手段只需报纯物理 3 元组（暴露时间 exposure、预计净拉开距离 deltaGap、消耗道具 item），
 * 由本类统一折算为与 NeedValue 同一货币（生命点）的净收益。
 * 拉不开距离（例如逼在墙角时步行后撤 deltaGap 骤降）时，未脱身缺口自动折入有效暴露时间，让高位移手段自然胜出，无需单招写特判。
 */
public record Displacement(double exposure, double deltaGap, String item, String extra) {
    /** 只耗一件（或不耗）的手段；extra = 同一次还要耗的第二件（风弹起跳后接珍珠） */
    public Displacement(double exposure, double deltaGap, String item) {
        this(exposure, deltaGap, item, null);
    }

    /** 脱身安全距离（格）：拉开到近战威胁圈外 */
    public static final double SAFE_GAP = 6.0;

    /** 有效暴露 tick：deltaGap ≥ SAFE_GAP 时等于原 exposure；不足时按缺口补进窗口 H 内的继续挨打时间 */
    public double effectiveExposure() {
        double frac = Math.clamp(deltaGap / SAFE_GAP, 0.0, 1.0);
        return exposure + (1.0 - frac) * Math.max(0.0, NeedValue.H - exposure);
    }

    /** 统一生命点净收益（HEAL = 拉开再吃；AVOID = 脱身） */
    public double value(Snapshot s, Need need) {
        double exp = effectiveExposure();
        return (need == Need.HEAL ? NeedValue.gapThenEat(s, exp, item) : NeedValue.escape(s, exp, item)) - NeedValue.cost(s, extra);
    }
}
