package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/**
 * 失足 / 虚空自救选做法的效用（design/fall_rescue.md §5）：
 * U = −[p · 损失(成了剩下的伤) + (1 − p) · 损失(没成)] − 耗材，货币同 NeedValue（生命点，死 = DEATH）
 */
public final class RescueUtility {
    private RescueUtility() {}

    /** 挨 taken 的损失：血 + 这条命没了的期望代价 */
    static double loss(double taken, double ehp) {
        return io.github.noncontextual.playerecho.brain.skill.style.ActionEffect.loss(taken, ehp);
    }

    /** 掉进虚空：整条命 */
    static double voidLoss(double ehp) {
        return ehp + NeedValue.DEATH;
    }

    static double value(double p, double residual, double failLoss, double ehp, double cost) {
        return -(p * loss(residual, ehp) + (1 - p) * failLoss) - cost;
    }

    /**
     * 按时机出手的做法（水桶、放块、风弹）成的概率：执行方定的出手 tick = 窗口中点 + round(N(0, sd))、不早于此刻（Descend.fall 的 plannedTick），
     * 落在窗口 [a, b] 里才成；sd = 0（档 3）恒成
     */
    static double timing(int[] w, double sd) {
        if (w == null) return 0;
        if (sd <= 0) return 1;
        int mid = (w[0] + w[1]) / 2;
        double hi = phi((w[1] - mid + 0.5) / sd), lo = w[0] == 0 ? 0 : phi((w[0] - mid - 0.5) / sd);
        return Math.max(0, hi - lo);
    }

    /**
     * 珍珠落得上去的概率：档 3 只在此刻视角扔得上时扔，恒成；档 0–2 照解加这一次的瞄准误差扔（偏航、俯仰各 N(0, sd)），
     * 两个都在落点窗口角半径 tol 内才落得上。不算"转了 12 tick 慌了、此刻视角扔得上就扔"那条，偏保守
     */
    static double aim(int tier, double tol, double sd) {
        if (tier >= 3 || sd <= 0) return 1;
        double one = 2 * phi(tol / sd) - 1;
        return one * one;
    }

    /**
     * 选一种（utility_unify_1211.md「近似平手」）：偏好 pref 低于人群中心 ref 的扣使用代价，扣完仍比不动值得多的才算，平手带内按偏好抽；−1 = 不动。
     * 熟练度只在 u 的把握里
     */
    public static int choose(double[] u, boolean[] ok, double[] pref, double[] ref, double still, Rng rng) {
        NeedLayer.Table need = NeedLayer.Table.get();
        double[] v = u.clone();
        boolean[] in = ok.clone();
        WeightedChoice.prefCost(v, in, pref, ref, need.prefCost());
        for (int i = 0; i < v.length; i++) in[i] &= v[i] > still;
        return WeightedChoice.nearTie(v, pref, in, need.tieBand(), rng);
    }

    /** 取值 ≤ x 的概率（执行方按 round(sample) 取整、不小于 0 的整数 tick） */
    static double atMost(io.github.noncontextual.playerecho.brain.core.Dist d, double x) {
        if (x < 0) return 0;
        if (d instanceof io.github.noncontextual.playerecho.brain.core.Dist.Fixed f) return Math.max(0, Math.round(f.v())) <= x ? 1 : 0;
        if (d instanceof io.github.noncontextual.playerecho.brain.core.Dist.Uniform u && u.integer()) {
            double lo = Math.round(u.lo()), hi = Math.round(u.hi());
            return Math.max(0, Math.min(1, (Math.floor(x) - lo + 1) / (hi - lo + 1)));
        }
        // 其余分布：固定种子抽 256 次（不动兵自己的随机流）
        Rng r = Rng.seeded(0x0E1F);
        int n = 256, hit = 0;
        for (int i = 0; i < n; i++) if (Math.max(0, Math.round(d.sample(r))) <= x) hit++;
        return hit / (double) n;
    }

    /** 标准正态分布函数（Abramowitz–Stegun 7.1.26，误差 < 1.5e-7） */
    static double phi(double z) {
        double x = Math.abs(z) / Math.sqrt(2), t = 1 / (1 + 0.3275911 * x);
        double erf = 1 - ((((1.061405429 * t - 1.453152027) * t + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * Math.exp(-x * x);
        return z >= 0 ? 0.5 * (1 + erf) : 0.5 * (1 - erf);
    }
}
