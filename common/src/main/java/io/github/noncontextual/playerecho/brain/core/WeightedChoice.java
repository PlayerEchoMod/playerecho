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

    /**
     * 偏好 → 使用代价（UESC1216）：pref = 这名 Bot 对这个做法的偏好，ref = 同一偏好在人群分布中心的值（data.HabitCentre）；
     * 代价 = cost × max(0, 1 − pref / ref)：不低于参考值的不扣，偏好 0 扣满；ref ≤ 0 不扣。熟练度（档）与标签系数不进代价
     */
    public static double prefCost(double pref, double ref, double cost) {
        return cost <= 0 || !(ref > 0) ? 0 : cost * Math.max(0, 1 - Math.max(0, pref) / ref);
    }

    /** in 里有期望值的项各扣自己的使用代价（{@link #prefCost(double, double, double)}），原地改 v */
    public static void prefCost(double[] v, boolean[] in, double[] pref, double[] ref, double cost) {
        for (int i = 0; i < v.length; i++) if (in[i] && Double.isFinite(v[i])) v[i] -= prefCost(pref[i], ref[i], cost);
    }

    /**
     * 近似平手里按权重抽（UESC1216）：v 已扣过使用代价；in 里期望值比最优低超过 band 的去掉（NaN = 没有血量口径，算平手）；剩下的按 w 抽，w 全为 0 时取期望值最高的
     * （偏好 0 不否决明显最好的那个）。只剩一个不抽签；没有返回 -1。CandidateSets（避险 / 回血）与 EscapeSlot.comboPick 共用
     */
    public static int nearTie(double[] v, double[] w, boolean[] in, double band, Rng rng) {
        double best = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < v.length; i++) if (in[i] && Double.isFinite(v[i])) best = Math.max(best, v[i]);
        int alive = 0, top = -1;
        double sum = 0;
        for (int i = 0; i < v.length; i++) {
            if (!in[i] || Double.isFinite(v[i]) && v[i] < best - band) continue;
            alive++;
            sum += w[i];
            if (top < 0 || score(v[i]) > score(v[top])) top = i;
        }
        if (alive <= 1 || sum <= 0) return top;
        double r = rng.nextDouble() * sum;
        int pick = -1;
        for (int i = 0; i < v.length; i++) {
            if (!in[i] || Double.isFinite(v[i]) && v[i] < best - band || w[i] <= 0) continue;
            pick = i;
            if ((r -= w[i]) < 0) break;
        }
        return pick;
    }

    private static double score(double v) {
        return Double.isNaN(v) ? Double.NEGATIVE_INFINITY : v;
    }
}
