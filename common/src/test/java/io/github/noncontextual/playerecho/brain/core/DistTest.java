package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DistTest {
    private static final int N = 50_000;

    private static double mean(Dist d, long seed) {
        Rng rng = Rng.seeded(seed);
        double s = 0;
        for (int i = 0; i < N; i++) s += d.sample(rng);
        return s / N;
    }

    @Test
    void uniformIntegerCoversClosedRange() {
        Rng rng = Rng.seeded(1);
        boolean lo = false, hi = false;
        for (int i = 0; i < 1000; i++) {
            double v = new Dist.Uniform(2, 5, true).sample(rng);
            assertTrue(v >= 2 && v <= 5 && v == Math.rint(v));
            lo |= v == 2;
            hi |= v == 5;
        }
        assertTrue(lo && hi);
    }

    @Test
    void means() {
        assertEquals(7, mean(new Dist.Fixed(7), 2));
        assertEquals(0, mean(new Dist.Normal(0, 1.5, false), 3), 0.05);
        assertEquals(0.85, mean(new Dist.Bernoulli(0.85), 4), 0.01);
        assertEquals(3.5 + 0.8, mean(new Dist.ExGaussian(3.5, 0.6, 0.8, 1, 40), 5), 0.05);
        double empirical = (2 * 2 + 3 * 99 + 4 * 44 + 5 * 3) / 148.0;
        assertEquals(empirical, mean(new Dist.Empirical(new double[]{2, 3, 4, 5}, new double[]{2, 99, 44, 3}), 6), 0.02);
    }

    /** 合法但极小的形状参数：两个 Gamma 都下溢成 0 时原写法是 0/0 = NaN */
    @Test
    void betaWithTinyShapesStaysFinite() {
        Rng rng = Rng.seeded(13);
        for (int i = 0; i < 1000; i++) {
            double v = new Dist.Beta(1e-300, 1e-300).sample(rng);
            assertTrue(v >= 0 && v <= 1, "v = " + v);
        }
        assertThrows(IllegalArgumentException.class, () -> new Dist.Beta(Double.POSITIVE_INFINITY, 1));
        assertThrows(IllegalArgumentException.class, () -> new Dist.Beta(Double.NaN, 1));
    }

    @Test
    void exGaussianClamped() {
        Rng rng = Rng.seeded(7);
        for (int i = 0; i < 10_000; i++) {
            double v = new Dist.ExGaussian(5, 1, 3, 2, 8).sample(rng);
            assertTrue(v >= 2 && v <= 8);
        }
    }

    @Test
    void newDistributions() {
        assertEquals(1.9 / 8.5, mean(new Dist.Beta(1.9, 6.6), 8), 0.005);
        assertEquals(0.5 / 13.9, mean(new Dist.Beta(0.5, 13.4), 9), 0.003, "shape < 1 分支");
        assertEquals(0.15 * 2 / 14.0, mean(new Dist.ZeroInflatedBeta(0.85, 2, 12), 10), 0.003, "总体均值 0.021");
        Rng rng = Rng.seeded(12);
        int zero = 0, below = 0;
        for (int i = 0; i < N; i++) {
            if (new Dist.ZeroInflatedBeta(0.85, 2, 12).sample(rng) == 0) zero++;
            if (new Dist.LogNormal(4, 0.4).sample(rng) < 4) below++;
        }
        assertEquals(0.85, zero / (double) N, 0.01);
        assertEquals(0.5, below / (double) N, 0.01, "lognormal 的中位 = median");
        Dist.BucketPmf pmf = new Dist.BucketPmf(new int[]{0, 3, 7, 13}, new int[]{2, 6, 12, 20}, new double[]{0.47, 0.25, 0.19, 0.09});
        int[] bucket = new int[4];
        for (int i = 0; i < N; i++) {
            int v = (int) pmf.sample(rng);
            bucket[v <= 2 ? 0 : v <= 6 ? 1 : v <= 12 ? 2 : 3]++;
            assertTrue(v >= 0 && v <= 20);
        }
        assertEquals(0.47, bucket[0] / (double) N, 0.01);
        assertEquals(0.09, bucket[3] / (double) N, 0.01);
        for (int i = 0; i < 1000; i++) {
            double v = new Dist.ExGaussian(9.5, 0.9, 4, 5, 40, true).sample(rng);
            assertEquals(Math.rint(v), v, "离散 ex-Gaussian 取整");
        }
        assertEquals(0, new Dist.Clamped(new Dist.Normal(-5, 0.1, false), 0, 10).sample(rng));
    }
}
