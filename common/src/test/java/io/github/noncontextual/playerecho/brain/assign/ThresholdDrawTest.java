package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PatchedRegistry;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Q5（作者 10-31「改」，param_layers §6、I16）：开吃门、被围判定、珍珠逃生的阈值改每兵数值习惯（AC-C6-3 / AC-PE-1 / 被围判定改写稿，AC §22.3 末段）：
 * 2,000 兵中位与现行值差 ≤ 2%、10–90 分位宽度 > 0；成对阈值共用一个倍数，逐兵近门 &lt; 远门、内圈 &lt; 外圈（含 habitSpread ≠ 1 的测试阵营）；
 * 两组 ln 倍数的样本相关与 0 的差 ≤ z 个标准误（Fisher，z = 4.89）。
 */
class ThresholdDrawTest {
    static final int N = 2000;
    static final String[] PATHS = {"gapGate.near", "gapGate.far", "surround.inner", "surround.outer", "escapePearl.near"};
    static final double[] CENTER = {3.5, 6, 4, 6, 6};

    @Test
    void perUnitThresholds() throws Exception {
        ContentRegistry reg = ContentRegistry.get();
        ContentRegistry wide = PatchedRegistry.load("factions/null.json", o -> o.addProperty("habitSpread", 3.0));
        ContentRegistry tight = PatchedRegistry.load("factions/null.json", o -> o.addProperty("habitSpread", 0.3));
        for (var e : Map.of("habitSpread 1", reg, "habitSpread 3", wide, "habitSpread 0.3", tight).entrySet()) {
            double[][] v = new double[PATHS.length][N];
            double[] lg = new double[N], ls = new double[N], lp = new double[N];
            int bad = 0;
            for (String rank : new String[]{"soldier", "commander"}) {
                for (int i = 0; i < N; i++) {
                    long seed = rank.hashCode() * 1_000_003L + 400_000 + i;
                    HabitDraw.Result r = UnitDraw.unit(e.getValue(), rank, Rng.seeded(seed), seed);
                    for (int k = 0; k < PATHS.length; k++) {
                        v[k][i] = r.profile().num(PATHS[k], -1);
                        assertEquals(r.drawn().get(PATHS[k]), v[k][i], 0, PATHS[k] + " drawn = habit");
                    }
                    if (!(v[0][i] < v[1][i]) || !(v[2][i] < v[3][i])) bad++;
                    // 放下距离 = 本兵近门（协调者 10-31：同一条规则的另一面）
                    assertEquals(v[0][i], r.profile().num("eatInterrupt.dist", -1), 1e-12, "eatInterrupt.dist = gapGate.near");
                    // 成对阈值的倍数逐位相同（10-31 审计 #9）
                    double mg = r.drawn().get("threshold.m.gap"), ms = r.drawn().get("threshold.m.surround");
                    assertEquals(v[0][i] / 3.5, mg, 1e-12);
                    assertEquals(v[1][i] / 6, mg, 1e-12);
                    assertEquals(v[2][i] / 4, ms, 1e-12);
                    assertEquals(v[3][i] / 6, ms, 1e-12);
                    lg[i] = Math.log(r.drawn().get("threshold.m.gap"));
                    ls[i] = Math.log(r.drawn().get("threshold.m.surround"));
                    lp[i] = Math.log(r.drawn().get("threshold.m.pearl"));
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
                double rgs = corr(lg, ls), rgp = corr(lg, lp), rsp = corr(ls, lp), sq = Math.sqrt(N - 3);
                sb.append(String.format(" r(gap,surround) %.4f r(gap,pearl) %.4f r(surround,pearl) %.4f; sd(ln m) %.4f", rgs, rgp, rsp, sd(lg)));
                // sd(ln m) = 0.15 × habitSpread：样本标准差的标准误 ≈ σ / √(2(n − 1))，按 §22.0 的 z
                double hs = e.getKey().equals("habitSpread 1") ? 1 : e.getKey().equals("habitSpread 3") ? 3 : 0.3, want = 0.15 * hs;
                for (double[] l : new double[][]{lg, ls, lp}) {
                    double zsd = (sd(l) - want) / (want / Math.sqrt(2.0 * (N - 1)));
                    assertTrue(Math.abs(zsd) <= 4.89, e.getKey() + " sd(ln m) " + sd(l) + " want " + want + " z " + zsd);
                }
                for (double r : new double[]{rgs, rgp, rsp}) assertTrue(Math.abs(0.5 * Math.log((1 + r) / (1 - r))) * sq <= 4.89, e.getKey() + " groups independent r = " + r);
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
