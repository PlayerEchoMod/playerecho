package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.LeaderDraws;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-CMD-23 ①：听到延迟按 §4.2 参数表；另查拴绳、搜索半径、近身掷签的抽签范围 */
class HearDelayTest {
    static double median(int[] a) {
        int[] b = a.clone();
        Arrays.sort(b);
        return b.length % 2 == 1 ? b[b.length / 2] : (b[b.length / 2 - 1] + b[b.length / 2]) / 2.0;
    }

    /** 各档 10000 名兵（每名先抽习惯倍数）各听一次：档 3 最小值 ≥ 3 tick，中位数 档 1 > 档 2 > 档 3，档 3 中位数 ∈ [7, 11]；全部 ∈ [3, 60] */
    @Test
    void tiers() {
        double[] med = new double[4];
        for (int tier = 1; tier <= 3; tier++) {
            SplittableRandom r = new SplittableRandom(4200 + tier);
            int[] d = new int[10000];
            for (int i = 0; i < d.length; i++) d[i] = LeaderDraws.hearDelay(r, LeaderDraws.hearHabit(r), tier);
            for (int v : d) assertTrue(v >= LeaderDraws.HEAR_MIN && v <= LeaderDraws.HEAR_MAX, "tier " + tier + ": " + v);
            med[tier] = median(d);
        }
        assertTrue(med[1] > med[2] && med[2] > med[3], Arrays.toString(med));
        assertTrue(med[3] >= 7 && med[3] <= 11, "tier 3 median " + med[3]);
    }

    /**
     * 同一兵 1000 次：每次听到都重新抽（不是只抽一次），取值按对数正态（中位 12 × 习惯 × 档乘数，σ 0.3）；在截断之外的范围上做 K-S 检验，p > 0.01
     */
    @Test
    void perSoldierDistribution() {
        SplittableRandom r = new SplittableRandom(77);
        double habit = 1.1, tier = 2, mu = Math.log(LeaderDraws.HEAR_CENTRE * habit * LeaderDraws.tierFactor(tier));
        int n = 1000, distinct;
        double[] z = new double[n];
        SplittableRandom copy = new SplittableRandom(77);
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int i = 0; i < n; i++) {
            seen.add(LeaderDraws.hearDelay(r, habit, tier));
            z[i] = copy.nextGaussian();
        }
        distinct = seen.size();
        assertTrue(distinct > 5, "draws do not vary: " + distinct);
        // 同一序列下 z 是每次抽到的标准正态：ln(延迟) = mu + 0.3 z。对 z 做 K-S（对正态），即按参数表的对数正态
        Arrays.sort(z);
        double dmax = 0;
        for (int i = 0; i < n; i++) {
            double f = phi(z[i]);
            dmax = Math.max(dmax, Math.max(Math.abs(f - (double) i / n), Math.abs((i + 1.0) / n - f)));
        }
        double p = ksP(dmax, n);
        assertTrue(p > 0.01, "K-S p = " + p + " D = " + dmax);
        // 用同一个 z 算出的延迟与 hearDelay 一致（延迟确实由这个对数正态得出）
        SplittableRandom a = new SplittableRandom(5), b = new SplittableRandom(5);
        for (int i = 0; i < 200; i++) {
            double want = Math.max(3, Math.min(60, Math.exp(mu + LeaderDraws.HEAR_EACH_SIGMA * b.nextGaussian())));
            assertEquals(Math.round(want), LeaderDraws.hearDelay(a, habit, tier));
        }
    }

    @Test
    void habitsInRange() {
        SplittableRandom r = new SplittableRandom(9);
        double sum = 0;
        for (int i = 0; i < 5000; i++) {
            double l = LeaderDraws.leash(r), s = LeaderDraws.switchInMelee(r), q = LeaderDraws.searchRadius(r);
            assertTrue(l >= 8 && l <= 32, "leash " + l);
            assertTrue(s > 0 && s < 1, "switch " + s);
            assertTrue(q > 0, "search " + q);
            sum += s;
        }
        assertTrue(Math.abs(sum / 5000 - 0.4) < 0.02, "switch mean " + sum / 5000);
    }

    static double phi(double x) {
        return 0.5 * (1 + erf(x / Math.sqrt(2)));
    }

    static double erf(double x) {
        double t = 1 / (1 + 0.3275911 * Math.abs(x));
        double y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * Math.exp(-x * x);
        return x >= 0 ? y : -y;
    }

    /** Kolmogorov 分布的上尾概率（渐近） */
    static double ksP(double d, int n) {
        double l = (Math.sqrt(n) + 0.12 + 0.11 / Math.sqrt(n)) * d, s = 0;
        for (int k = 1; k <= 100; k++) s += 2 * Math.pow(-1, k - 1) * Math.exp(-2 * k * k * l * l);
        return Math.max(0, Math.min(1, s));
    }
}
