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
}
