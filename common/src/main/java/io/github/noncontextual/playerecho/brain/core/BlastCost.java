package io.github.noncontextual.playerecho.brain.core;

/**
 * 一次爆炸对敌 / 对友的净值（design/tnt_friendly_avoid_1210.md §2、§4.2）：Σ敌 raw − λ × Σ友 raw，raw = 原版伤害（{@link Blast#raw}，暴露 1）。
 * 轰炸选落点与引爆场上爆炸物共用这一处；纯函数
 */
public final class BlastCost {
    private BlastCost() {}

    /** λ：自家一份伤害折几份对敌伤害（AI 助手代定 12-10） */
    public static final double FRIEND_WEIGHT = 3.0;

    /** 原版伤害（暴露 1）在 d 处；友方按 d − margin（散布让落点偏向自己人时的保守量） */
    public static double friendRaw(double d, double power, double margin) {
        return Blast.raw(Math.max(0, d - margin), power, 1);
    }

    /**
     * 爆心 (cx, cy, cz)、威力 power：xyz 每 3 个一组是单位的脚，side[i] = +1 敌、−1 友、0 中立；n = 单位数。
     * 返回 Σ敌 raw − FRIEND_WEIGHT × Σ友 raw(d − margin)
     */
    public static double net(double cx, double cy, double cz, double power, double margin, double[] xyz, int[] side, int n) {
        double enemy = 0, friend = 0;
        for (int i = 0; i < n; i++) {
            int k = side[i];
            if (k == 0) continue;
            double dx = xyz[3 * i] - cx, dy = xyz[3 * i + 1] - cy, dz = xyz[3 * i + 2] - cz;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (k > 0) enemy += Blast.raw(d, power, 1);
            else friend += friendRaw(d, power, margin);
        }
        return enemy - FRIEND_WEIGHT * friend;
    }
}
