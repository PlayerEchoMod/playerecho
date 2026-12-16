package io.github.noncontextual.playerecho.brain.core;

/**
 * 选招三步（docs/design/param_layers.md §4.1，作者 10-30 / Q8 10-31）：①能不能用（不可用、权重 ≤ 0 去掉）→ ②只留整数档最高的一档
 * （松紧系数 k > 0 时次一档按 w × k 进入、低 2 档以下为 0）→ ③同档按权重抽。冷却、情境不允许都在第 1 步去掉，这一 tick 落到下一档。
 * 第 1 步后没有选项返回 −1（空集：这一 tick 不选，下个决策点重选，§4.4）。
 */
public final class TierPick {
    private TierPick() {}

    /** 下标；空集 −1。抽法与 WeightedChoice.pick 相同（r = U × Σw，逐项减），同档时与改前逐位相同 */
    public static int pick(double[] w, boolean[] ok, int[] tier, double k, Rng rng) {
        int n = w.length;
        boolean[] alive = new boolean[n];
        int top = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) if (alive[i] = ok[i] && w[i] > 0) top = Math.max(top, tier[i]);
        if (top == Integer.MIN_VALUE) return -1;
        double[] ww = new double[n];
        double sum = 0;
        for (int i = 0; i < n; i++) if (alive[i]) sum += ww[i] = factor(tier[i], top, k) == 1 ? w[i] : w[i] * factor(tier[i], top, k);
        if (sum <= 0) return -1;
        double r = rng.nextDouble() * sum;
        int last = -1;
        for (int i = 0; i < n; i++) {
            if (ww[i] <= 0) continue;
            last = i;
            r -= ww[i];
            if (r < 0) return i;
        }
        return last;
    }

    /**
     * 分组的选招（MACE §4.4.9，作者 11-01 次序裁决）：第 2 步"只留最高整数档"只在同一组（group 相同）内比；组与组之间按组里第 1 步后留下的权重和比，不按档。
     * 组内按档筛完，组的权重和按筛后权重的比例分给留下的项；组内没有被档筛掉的项时各项权重原样，所以只有一组、或各组内同档时与 pick 逐位相同
     */
    public static int pickGrouped(double[] w, boolean[] ok, int[] tier, int[] group, double k, Rng rng) {
        double[] ww = grouped(w, ok, tier, group, k);
        double sum = 0;
        for (double x : ww) sum += x;
        if (sum <= 0) return -1;
        double r = rng.nextDouble() * sum;
        int last = -1;
        for (int i = 0; i < ww.length; i++) {
            if (ww[i] <= 0) continue;
            last = i;
            r -= ww[i];
            if (r < 0) return i;
        }
        return last;
    }

    /** pickGrouped 抽签用的各项权重（未归一；第 1 步去掉的与组内档筛掉的为 0） */
    public static double[] grouped(double[] w, boolean[] ok, int[] tier, int[] group, double k) {
        int n = w.length;
        double[] ww = new double[n];
        boolean[] done = new boolean[n];
        for (int g0 = 0; g0 < n; g0++) {
            if (done[g0]) continue;
            int g = group[g0];
            int top = Integer.MIN_VALUE;
            double mass = 0;
            for (int i = 0; i < n; i++) {
                if (group[i] != g) continue;
                done[i] = true;
                if (ok[i] && w[i] > 0) {
                    top = Math.max(top, tier[i]);
                    mass += w[i];
                }
            }
            if (top == Integer.MIN_VALUE) continue;
            double kept = 0;
            boolean cut = false;
            for (int i = 0; i < n; i++) {
                if (group[i] != g || !(ok[i] && w[i] > 0)) continue;
                double f = factor(tier[i], top, k);
                cut |= f != 1;
                kept += ww[i] = f == 1 ? w[i] : w[i] * f;
            }
            if (!cut || kept <= 0) continue;
            for (int i = 0; i < n; i++) if (group[i] == g && ww[i] > 0) ww[i] = mass * ww[i] / kept;
        }
        return ww;
    }

    /** pickGrouped 的归一概率（空集全 0） */
    public static double[] groupedProbabilities(double[] w, boolean[] ok, int[] tier, int[] group, double k) {
        double[] ww = grouped(w, ok, tier, group, k);
        double sum = 0;
        for (double x : ww) sum += x;
        if (sum > 0) for (int i = 0; i < ww.length; i++) ww[i] /= sum;
        return ww;
    }

    /** 三步后的归一概率（空集全 0） */
    public static double[] probabilities(double[] w, boolean[] ok, int[] tier, double k) {
        int n = w.length;
        boolean[] alive = new boolean[n];
        for (int i = 0; i < n; i++) alive[i] = ok[i] && w[i] > 0;
        return within(w, alive, tier, k);
    }

    /** 第 2、3 步：alive 里只留最高档（k 见类注释）；同档权重全为 0 时在该档内均匀抽（防御分支，合规数据下第 1 步已去掉权重 0，AC-PARAM-7②） */
    static double[] within(double[] w, boolean[] alive, int[] tier, double k) {
        int n = w.length;
        int top = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) if (alive[i]) top = Math.max(top, tier[i]);
        double[] p = new double[n];
        if (top == Integer.MIN_VALUE) return p;
        double sum = 0;
        int count = 0;
        for (int i = 0; i < n; i++) {
            if (!alive[i]) continue;
            double f = factor(tier[i], top, k);
            if (f <= 0) continue;
            sum += w[i] * f;
            count++;
        }
        for (int i = 0; i < n; i++) {
            if (!alive[i]) continue;
            double f = factor(tier[i], top, k);
            if (f <= 0) continue;
            p[i] = sum > 0 ? w[i] * f / sum : tier[i] == top ? 1.0 / countTop(alive, tier, top) : 0;
        }
        return p;
    }

    private static int countTop(boolean[] alive, int[] tier, int top) {
        int c = 0;
        for (int i = 0; i < alive.length; i++) if (alive[i] && tier[i] == top) c++;
        return c;
    }

    /** 档位因子：最高档 1，次一档 k，其余 0 */
    public static double factor(int tier, int top, double k) {
        return tier == top ? 1 : tier == top - 1 ? Math.max(0, k) : 0;
    }

    /** 测试钩子（AC-PARAM-7②）：绕过第 1 步的权重 0 筛选，直接给 alive 集合跑第 2、3 步 */
    public static double[] withinForTest(double[] w, boolean[] alive, int[] tier, double k) {
        return within(w, alive, tier, k);
    }
}
