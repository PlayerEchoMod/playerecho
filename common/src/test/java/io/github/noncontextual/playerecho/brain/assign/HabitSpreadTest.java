package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PatchedRegistry;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-PARAM-10 habitSpread（param_layers §5.2 表）：①h = 1 与不写同种子逐项相同；②h = 0.3 时偏好 / 物品倍数 ln 标准差 ∈ [0.9, 1.1] × 0.3σ，
 * 连续习惯样本标准差 ∈ [0.9, 1.1] × 变换后分布的理论标准差，类别份额与 h = 1 差 ≤ z 个标准误；③中心不变；④档位逐项不变。
 */
class HabitSpreadTest {
    static final int N = 2000;
    static final double Z = 4.89;

    static HabitDraw.Result unit(ContentRegistry reg, long seed) {
        return UnitDraw.unit(reg, "soldier", Rng.seeded(seed), seed);
    }

    @Test
    void identityAtOne() throws Exception {
        ContentRegistry real = ContentRegistry.get(), one = PatchedRegistry.load("factions/null.json", o -> o.addProperty("habitSpread", 1.0));
        for (long s = 0; s < 200; s++) {
            assertEquals(unit(real, s).drawn(), unit(one, s).drawn(), "seed " + s);
            assertEquals(unit(real, s).labels(), unit(one, s).labels(), "seed " + s);
        }
    }

    @Test
    void narrowAtPointThree() throws Exception {
        double h = 0.3;
        ContentRegistry base = ContentRegistry.get(), tight = PatchedRegistry.load("factions/null.json", o -> o.addProperty("habitSpread", h));
        double[] pref = new double[N], item = new double[N], aim = new double[N], retreat = new double[N], hold = new double[N], use = new double[N];
        int shieldTight = 0, shieldBase = 0, zeroTight = 0, zeroBase = 0, nz = 0;
        double baseItem = base.unit(ContentRegistry.NULL, "soldier").num("airEscape.glide", Double.NaN);
        for (int i = 0; i < N; i++) {
            long seed = 700_000 + i;
            HabitDraw.Result t = unit(tight, seed), b = unit(base, seed);
            Map<String, Double> d = t.drawn();
            pref[i] = Math.log(d.get("prefsUnit.engage.critTiming"));
            item[i] = Math.log(d.get("airEscape.glide") / baseItem);
            aim[i] = d.get("aim.speed");
            retreat[i] = d.get("retreatHp.enter");
            hold[i] = d.get("encircle.hold");
            double u = d.get("encircle.use");
            if (u == 0) zeroTight++; else use[nz++] = u;
            if (b.drawn().get("encircle.use") == 0) zeroBase++;
            if ("shield".equals(t.labels().get("offhand.default"))) shieldTight++;
            if ("shield".equals(b.labels().get("offhand.default"))) shieldBase++;
            // ④ 档位不受 habitSpread 影响
            for (Map.Entry<String, Double> e : b.drawn().entrySet()) if (e.getKey().startsWith("tier.")) assertEquals(e.getValue(), d.get(e.getKey()), e.getKey());
        }
        StringBuilder rep = new StringBuilder("AC-PARAM-10 h = 0.3, n = " + N + ":");
        // ② 偏好倍数 σ 0.4、物品倍数 σ 0.5
        band(rep, "prefsUnit ln sd", sd(pref), h * 0.4);
        band(rep, "item ln sd", sd(item), h * 0.5);
        // 对数正态 aim.speed：中位 1、σ 0.2 → 0.06
        double s1 = h * 0.2;
        band(rep, "aim.speed sd", sd(aim), Math.sqrt(Math.exp(s1 * s1) * (Math.exp(s1 * s1) - 1)));
        // 截断正态 retreatHp.enter：mu 8、sd 1 → 0.3，截 [6.5, 9.5]（截断几乎不起作用，数值积分算理论值）
        band(rep, "retreatHp.enter sd", sd(retreat), truncNormalSd(8, h * 1, 6.5, 9.5));
        // Beta(2, 2)：κ = 4 → κ' = 5 / h² − 1，方差 m(1 − m) / (κ' + 1)
        double k2 = 5 / (h * h) - 1;
        band(rep, "encircle.hold sd", sd(hold), Math.sqrt(0.25 / (k2 + 1)));
        // 零膨胀 Beta(3, 2)：零的份额不变，非零部分 κ = 5 → κ' = 6 / h² − 1
        double k3 = 6 / (h * h) - 1;
        band(rep, "encircle.use nonzero sd", sd(Arrays.copyOf(use, nz)), Math.sqrt(0.6 * 0.4 / (k3 + 1)));
        two(rep, "encircle.use P(0)", zeroTight, zeroBase);
        // 类别：offhand.default 份额不变
        two(rep, "offhand.default shield", shieldTight, shieldBase);
        // ③ 中心
        double[] a = aim.clone();
        Arrays.sort(a);
        assertEquals(1.0, a[N / 2], Z * 1.2533 * s1 / Math.sqrt(N), "aim.speed median");
        assertEquals(8.0, Arrays.stream(retreat).average().orElse(0), Z * h / Math.sqrt(N), "retreatHp.enter mean");
        assertEquals(0.5, Arrays.stream(hold).average().orElse(0), Z * Math.sqrt(0.25 / (k2 + 1) / N), "encircle.hold mean");
        System.out.println(rep);
    }

    static void band(StringBuilder rep, String what, double got, double want) {
        rep.append(String.format(" %s %.4f (theory %.4f, ratio %.3f);", what, got, want, got / want));
        assertTrue(got >= 0.9 * want && got <= 1.1 * want, what + " " + got + " vs " + want);
    }

    static void two(StringBuilder rep, String what, int a, int b) {
        double p = (a + b) / (2.0 * N), se = Math.sqrt(p * (1 - p) * 2.0 / N), z = (a - b) / (double) N / se;
        rep.append(String.format(" %s %d vs %d z %.2f;", what, a, b, z));
        assertTrue(Math.abs(z) <= Z, what + " z " + z);
    }

    static double sd(double[] x) {
        double m = Arrays.stream(x).average().orElse(0), v = 0;
        for (double e : x) v += (e - m) * (e - m);
        return Math.sqrt(v / (x.length - 1));
    }

    static double truncNormalSd(double mu, double sd, double lo, double hi) {
        double w = 0, m1 = 0, m2 = 0;
        for (int i = 0; i < 200_000; i++) {
            double x = lo + (hi - lo) * (i + 0.5) / 200_000, f = Math.exp(-0.5 * Math.pow((x - mu) / sd, 2));
            w += f;
            m1 += f * x;
            m2 += f * x * x;
        }
        m1 /= w;
        return Math.sqrt(m2 / w - m1 * m1);
    }
}
