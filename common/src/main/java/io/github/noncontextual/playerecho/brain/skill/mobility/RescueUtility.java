package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/**
 * 失足 / 虚空自救选做法的效用（design/fall_rescue.md §5）：
 * U = −[p · 损失(成了剩下的伤) + (1 − p) · 损失(没成)] − 耗材，货币同 NeedValue（生命点，死 = DEATH）。
 * 先去掉比最好的差 band 以上的，剩下的才按习惯（档 + 每兵权重）破平手（MaceDefence 防锤的写法）；习惯不否决（tieWeights）
 */
final class RescueUtility {
    private RescueUtility() {}

    /** 挨 taken 的损失：血 + 这条命没了的期望代价 */
    static double loss(double taken, double ehp) {
        return taken + NeedValue.DEATH * NeedValue.death(taken, ehp);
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

    /** 能用、且效用不比最好的差 band 以上 */
    static boolean[] nearBest(double[] u, boolean[] ok, double band) {
        double best = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < u.length; i++) if (ok[i]) best = Math.max(best, u[i]);
        boolean[] keep = new boolean[u.length];
        for (int i = 0; i < u.length; i++) keep[i] = ok[i] && u[i] >= best - band;
        return keep;
    }

    /**
     * 近似平手里破平手的权重：留下的里有权重 &gt; 0 的就只按它们抽（权重 0 = 平手时不选它）；留下的全是 0 时均分——
     * 习惯权重不否决唯一能用或明显最好的救命做法（design/fall_rescue.md §5；要整个关掉一种做法用 fallRescue.disabled / voidRescue.disabled）
     */
    static double[] tieWeights(double[] w, boolean[] keep) {
        boolean any = false;
        for (int i = 0; i < w.length; i++) any |= keep[i] && w[i] > 0;
        double[] t = new double[w.length];
        for (int i = 0; i < w.length; i++) t[i] = !keep[i] ? 0 : any ? Math.max(0, w[i]) : 1;
        return t;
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
        io.github.noncontextual.playerecho.brain.core.Rng r = io.github.noncontextual.playerecho.brain.core.Rng.seeded(0x0E1F);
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
