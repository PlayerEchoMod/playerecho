package io.github.noncontextual.playerecho.unit;

import java.util.SplittableRandom;

/**
 * 领袖命令用到的每兵抽签（leader_commands §4.1、§4.2 参数表）。随机源是每兵自己的 SplittableRandom（不经 Rng.of，不进决策记录的抽取计数），
 * 只在出兵时抽习惯、在听到命令时抽一次延迟：出兵默认下序号不变，一次也不抽（§11）
 */
public final class LeaderDraws {
    private LeaderDraws() {}

    public static final double HEAR_CENTRE = 12, HEAR_HABIT_SIGMA = 0.25, HEAR_EACH_SIGMA = 0.3;
    public static final int HEAR_MIN = 3, HEAR_MAX = 60;
    static final double LEASH_CENTRE = 16, LEASH_SIGMA = 0.2, LEASH_MIN = 8, LEASH_MAX = 32;
    static final double SEARCH_CENTRE = 8, SEARCH_SIGMA = 0.2;
    static final double SWITCH_CENTRE = 0.4, SWITCH_KAPPA = 6;

    static double lognormal(SplittableRandom r, double sigma) {
        return Math.exp(sigma * r.nextGaussian());
    }

    /** order.hearDelay 的每兵习惯倍数（出兵时抽一次） */
    public static double hearHabit(SplittableRandom r) {
        return lognormal(r, HEAR_HABIT_SIGMA);
    }

    /** reaction 档（1–3，取整）→ 乘数 1.3 / 1.0 / 0.75 */
    public static double tierFactor(double tier) {
        long t = Math.round(Math.max(1, Math.min(3, tier)));
        return t == 1 ? 1.3 : t == 3 ? 0.75 : 1.0;
    }

    /** 一次听到的延迟（tick）：12 × 习惯倍数 × 档乘数 × 每次对数正态（σ 0.3），截断 [3, 60] */
    public static int hearDelay(SplittableRandom r, double habit, double tier) {
        double d = HEAR_CENTRE * habit * tierFactor(tier) * lognormal(r, HEAR_EACH_SIGMA);
        return (int) Math.round(Math.max(HEAR_MIN, Math.min(HEAR_MAX, d)));
    }

    /** hold.leash：群体中心 16 格，对数正态 σ 0.2，截断 [8, 32] */
    public static double leash(SplittableRandom r) {
        return Math.max(LEASH_MIN, Math.min(LEASH_MAX, LEASH_CENTRE * lognormal(r, LEASH_SIGMA)));
    }

    /** attack.searchRadius：群体中心 8 格，对数正态 σ 0.2 */
    public static double searchRadius(SplittableRandom r) {
        return SEARCH_CENTRE * lognormal(r, SEARCH_SIGMA);
    }

    /** attack.switchInMelee：Beta(κ = 6) 围绕 0.4 */
    public static double switchInMelee(SplittableRandom r) {
        double a = gamma(r, SWITCH_KAPPA * SWITCH_CENTRE), b = gamma(r, SWITCH_KAPPA * (1 - SWITCH_CENTRE));
        return a / (a + b);
    }

    /** Marsaglia–Tsang，shape ≥ 1 */
    static double gamma(SplittableRandom r, double shape) {
        double d = shape - 1.0 / 3, c = 1 / Math.sqrt(9 * d);
        while (true) {
            double x = r.nextGaussian(), v = 1 + c * x;
            if (v <= 0) continue;
            v = v * v * v;
            double u = r.nextDouble();
            if (u < 1 - 0.0331 * x * x * x * x || Math.log(u) < 0.5 * x * x + d * (1 - v + Math.log(v))) return d * v;
        }
    }
}
