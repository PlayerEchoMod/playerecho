package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PatchedRegistry;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Q5（作者 10-31「改」，param_layers §6、I16）：被围判定、残血拉开的阈值改每兵数值习惯（AC-C6-3 / 被围判定改写稿，AC §22.3 末段）：
 * 2,000 兵中位与现行值差 ≤ 2%、10–90 分位宽度 > 0；成对阈值共用一个倍数，逐兵内圈 &lt; 外圈（含 habitSpread ≠ 1 的测试阵营）；
 * 两组 ln 倍数的样本相关与 0 的差 ≤ z 个标准误（Fisher，z = 4.89）。
 */
class ThresholdDrawTest {
    static final int N = 2000;
    static final String[] PATHS = {"surround.inner", "surround.outer", "retreat.patience"};
    static final double[] CENTER = {4, 6, 20};

    @Test
    void perUnitThresholds() throws Exception {
        ContentRegistry reg = ContentRegistry.get();
        ContentRegistry wide = PatchedRegistry.load("layers/null.json", o -> o.addProperty("habitSpread", 3.0));
        ContentRegistry tight = PatchedRegistry.load("layers/null.json", o -> o.addProperty("habitSpread", 0.3));
        for (var e : Map.of("habitSpread 1", reg, "habitSpread 3", wide, "habitSpread 0.3", tight).entrySet()) {
            double[][] v = new double[PATHS.length][N];
            double[] ls = new double[N], lr = new double[N];
            int bad = 0;
            for (String rank : new String[]{"soldier", "commander"}) {
                for (int i = 0; i < N; i++) {
                    long seed = rank.hashCode() * 1_000_003L + 400_000 + i;
                    HabitDraw.Result r = UnitDraw.unit(e.getValue(), rank, Rng.seeded(seed), seed);
                    for (int k = 0; k < PATHS.length; k++) {
                        v[k][i] = r.profile().num(PATHS[k], -1);
                        assertEquals(r.drawn().get(PATHS[k]), v[k][i], 0, PATHS[k] + " drawn = habit");
                    }
                    if (!(v[0][i] < v[1][i])) bad++;
                    // 成对阈值的倍数逐位相同（10-31 审计 #9）
                    double ms = r.drawn().get("threshold.m.surround");
                    assertEquals(v[0][i] / 4, ms, 1e-12);
                    assertEquals(v[1][i] / 6, ms, 1e-12);
                    ls[i] = Math.log(r.drawn().get("threshold.m.surround"));
                    lr[i] = Math.log(r.drawn().get("threshold.m.retreat"));
                }
                assertEquals(0, bad, e.getKey() + " " + rank + ": order violations");
                StringBuilder sb = new StringBuilder(String.format("Q5 %s %s n=%d order violations 0;", e.getKey(), rank, N));
                for (int k = 0; k < PATHS.length; k++) {
                    double[] s = v[k].clone();
                    Arrays.sort(s);
                    double med = s[N / 2], p10 = s[N / 10], p90 = s[N * 9 / 10];
                    sb.append(String.format(" %s med %.3f (center %.1f) p10 %.3f p90 %.3f;", PATHS[k], med, CENTER[k], p10, p90));
                    // 中位判据只对 habitSpread ≤ 1（σ ≤ 0.15，2% ≈ 4.7 个中位数标准误）；habitSpread 3 的夹具只测顺序与组间独立
                    if (!e.getKey().equals("habitSpread 3")) assertEquals(CENTER[k], med, CENTER[k] * 0.02, e.getKey() + " " + rank + " " + PATHS[k] + " median");
                    assertTrue(p90 - p10 > 0, PATHS[k] + " width");
                }
                double rsp = corr(ls, lr), sq = Math.sqrt(N - 3);
                sb.append(String.format(" r(surround,retreat) %.4f; sd(ln m) %.4f", rsp, sd(ls)));
                // sd(ln m) = 0.15 × habitSpread：样本标准差的标准误 ≈ σ / √(2(n − 1))，按 §22.0 的 z
                double hs = e.getKey().equals("habitSpread 1") ? 1 : e.getKey().equals("habitSpread 3") ? 3 : 0.3, want = 0.15 * hs;
                for (double[] l : new double[][]{ls, lr}) {
                    double zsd = (sd(l) - want) / (want / Math.sqrt(2.0 * (N - 1)));
                    assertTrue(Math.abs(zsd) <= 4.89, e.getKey() + " sd(ln m) " + sd(l) + " want " + want + " z " + zsd);
                }
                assertTrue(Math.abs(0.5 * Math.log((1 + rsp) / (1 - rsp))) * sq <= 4.89, e.getKey() + " groups independent r = " + rsp);
                System.out.println(sb);
                bad = 0;
            }
        }
    }

    static double corr(double[] a, double[] b) {
        double ma = Arrays.stream(a).average().orElse(0), mb = Arrays.stream(b).average().orElse(0), c = 0, va = 0, vb = 0;
        for (int i = 0; i < a.length; i++) {
            c += (a[i] - ma) * (b[i] - mb);
            va += (a[i] - ma) * (a[i] - ma);
            vb += (b[i] - mb) * (b[i] - mb);
        }
        return c / Math.sqrt(va * vb);
    }

    static double sd(double[] a) {
        double m = Arrays.stream(a).average().orElse(0), v = 0;
        for (double x : a) v += (x - m) * (x - m);
        return Math.sqrt(v / (a.length - 1));
    }
}
