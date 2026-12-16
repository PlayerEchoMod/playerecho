package io.github.noncontextual.playerecho.brain.core;

/**
 * 按物品选做法（docs/AC.md AC-WEIGHT-1..3，作者 10-28）：各做法的权重（styles.json 的基础权重 × 每兵习惯倍数，调用方读好）先去掉不可用的，
 * 剩下的归一后抽一个；全不可用或权重和为 0 返回 −1（调用方走诚实的兜底）。
 */
public final class WeightedChoice {
    private WeightedChoice() {}

    /** 下标；没有可选的返回 −1 */
    public static int pick(double[] w, boolean[] ok, Rng rng) {
        double sum = 0;
        for (int i = 0; i < w.length; i++) if (ok[i] && w[i] > 0) sum += w[i];
        if (sum <= 0) return -1;
        double r = rng.nextDouble() * sum;
        int last = -1;
        for (int i = 0; i < w.length; i++) {
            if (!ok[i] || w[i] <= 0) continue;
            last = i;
            r -= w[i];
            if (r < 0) return i;
        }
        return last;
    }

    /** 归一后的概率（不可用的为 0；全不可用时全 0） */
    public static double[] probabilities(double[] w, boolean[] ok) {
        double sum = 0;
        for (int i = 0; i < w.length; i++) if (ok[i] && w[i] > 0) sum += w[i];
        double[] p = new double[w.length];
        if (sum <= 0) return p;
        for (int i = 0; i < w.length; i++) p[i] = ok[i] && w[i] > 0 ? w[i] / sum : 0;
        return p;
    }
}
