package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-WEIGHT-1..3：按物品选做法 = 权重 → 去掉不可用 → 归一；权重取 defaults.json（失足自救 fallRescue.w：12-16 起只在效用近似平手里破平手，design/fall_rescue.md §5；空中逃生 airEscape） */
class WeightedChoiceTest {
    static final int N = 20000;

    private static double[] weights(String... keys) throws Exception {
        ResolvedProfile p = ContentRegistry.load(ContentRegistry.classpath()).unit("null", null);
        double[] w = new double[keys.length];
        for (int i = 0; i < keys.length; i++) {
            w[i] = p.num(keys[i], -1);
            assertTrue(w[i] > 0, "styles.json has no weight " + keys[i]);
        }
        return w;
    }

    static double[] fallRescue() throws Exception {
        return weights("fallRescue.w.steer", "fallRescue.w.water", "fallRescue.w.block", "fallRescue.w.wind", "fallRescue.w.elytra", "fallRescue.w.pearl");
    }

    static double[] airEscape() throws Exception {
        return weights("airEscape.glide", "airEscape.pearl");
    }

    /** 抽 N 次的频率与归一后的概率差 ≤ 4 个标准误；不可用的频率 = 0 */
    private static void check(double[] w, boolean[] ok, long seed) {
        Rng rng = Rng.seeded(seed);
        int[] n = new int[w.length];
        for (int i = 0; i < N; i++) {
            int k = WeightedChoice.pick(w, ok, rng);
            assertTrue(k >= 0 && ok[k]);
            n[k]++;
        }
        double[] p = WeightedChoice.probabilities(w, ok);
        for (int i = 0; i < w.length; i++) {
            double f = n[i] / (double) N, se = Math.sqrt(Math.max(p[i] * (1 - p[i]), 1e-12) / N);
            if (!ok[i]) assertEquals(0, n[i]);
            else assertTrue(Math.abs(f - p[i]) <= 4 * se + 1e-9, "option " + i + " freq " + f + " vs " + p[i]);
        }
    }

    private static boolean[] all(int n) {
        boolean[] ok = new boolean[n];
        java.util.Arrays.fill(ok, true);
        return ok;
    }

    @Test
    void allAvailableMatchesWeights() throws Exception {
        check(fallRescue(), all(6), 1);
        check(airEscape(), all(2), 2);
    }

    @Test
    void missingItemsRenormalize() throws Exception {
        for (double[] w : new double[][]{fallRescue(), airEscape()}) {
            for (int drop = 0; drop < w.length; drop++) {
                boolean[] ok = all(w.length);
                ok[drop] = false;
                check(w, ok, 10 + drop);
                double[] p = WeightedChoice.probabilities(w, ok);
                double sum = 0;
                for (double v : p) sum += v;
                assertEquals(1, sum, 1e-9);
            }
        }
    }

    @Test
    void nothingAvailableFallsBack() throws Exception {
        double[] w = fallRescue();
        assertEquals(-1, WeightedChoice.pick(w, new boolean[w.length], Rng.seeded(3)));
        assertEquals(-1, WeightedChoice.pick(new double[]{0, 0}, all(2), Rng.seeded(3)));
        for (double v : WeightedChoice.probabilities(w, new boolean[w.length])) assertEquals(0, v);
    }

    /** 近似平手（作者 12-16）：带外的不选；带内按权重抽；带内权重全 0 取期望值最高的；没有可选的 −1 */
    @Test
    void nearTieDropsClearlyWorseOptionsBeforeTheDraw() {
        double[] v = {-10, -3, -3.6};
        boolean[] in = {true, true, true};
        Rng low = seq(0.0), high = seq(0.99);
        assertEquals(1, WeightedChoice.nearTie(v, new double[]{100, 1, 1}, in, 1, low), "7 below the best: weight 100 does not bring it back");
        assertEquals(2, WeightedChoice.nearTie(v, new double[]{100, 1, 1}, in, 1, high));
        assertEquals(1, WeightedChoice.nearTie(v, new double[]{5, 0, 0}, in, 1, low), "tie members all weigh 0: the best value");
        assertEquals(0, WeightedChoice.nearTie(v, new double[]{1, 0, 0}, new boolean[]{true, false, false}, 1, low), "the only option, however bad");
        assertEquals(-1, WeightedChoice.nearTie(v, new double[]{1, 1, 1}, new boolean[3], 1, low));
    }

    /** 偏好 → 使用代价：各做法只看自己的偏好对人群中心的参考值；不低于参考值的不扣，偏好 0 扣满，参考值 ≤ 0 不扣 */
    @Test
    void prefCostChargesEachOptionAgainstItsOwnReference() {
        double[] v = {-5, -5, -5, -5};
        WeightedChoice.prefCost(v, new boolean[]{true, true, true, true}, new double[]{0.6, 0.5, 0.25, 0}, new double[]{0.5, 0.5, 0.5, 0.5}, 1.5);
        assertArrayEquals(new double[]{-5, -5, -5.75, -6.5}, v, 1e-12, "above or at the reference: nothing; half: half the cost; zero: the full 1.5");
        assertEquals(0, WeightedChoice.prefCost(0, 0, 1.5), "no reference: no cost");
        double[] nan = {Double.NaN};
        WeightedChoice.prefCost(nan, new boolean[]{true}, new double[]{0}, new double[]{1}, 1.5);
        assertTrue(Double.isNaN(nan[0]));
    }

    private static Rng seq(double x) {
        return new Rng() {
            public double nextDouble() { return x; }
            public float nextFloat() { return (float) x; }
            public int nextInt(int bound) { return 0; }
            public long nextLong() { return 0; }
            public boolean nextBoolean() { return false; }
            public double nextGaussian() { return 0; }
        };
    }
}
