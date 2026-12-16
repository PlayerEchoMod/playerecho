package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PatchedRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-CMD-6（单元部分，作者 10-31 Q13）：每兵习惯 free.roamRadius = LogNormal(中位 20, σ 0.5) 截 [4, 48]；不受档位影响；阵营 habitSpread 照乘；
 * GaitDraw 末尾追加（已有节点的抽值不变）
 */
class FreeRoamTest {
    static final int N = 4000;

    static double median(List<Double> l) {
        double[] a = l.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        return a[a.length / 2];
    }

    @Test
    void roamRadiusDistribution() {
        ContentRegistry reg = ContentRegistry.get();
        List<Double> all = new ArrayList<>();
        List<List<Double>> byTier = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (int i = 0; i < N; i++) {
            long seed = 910_000 + i;
            HabitDraw.Result r = UnitDraw.unit(reg, "soldier", Rng.seeded(seed), seed);
            Double v = r.drawn().get("free.roamRadius");
            assertNotNull(v, "free.roamRadius not drawn");
            assertTrue(v >= 4 && v <= 48, "out of [4, 48]: " + v);
            all.add(v);
            int t = (int) Math.round(r.drawn().getOrDefault("tier.base", 2.0));
            byTier.get(Math.max(1, Math.min(3, t)) - 1).add(v);
            assertEquals(v, r.profile().num("free.roamRadius", Double.NaN), 1e-12, "profile reads the drawn value");
        }
        double m = median(all);
        System.out.printf("AC-CMD-6 roamRadius: median %.2f (n=%d), tiers %s%n", m, N, Arrays.toString(byTier.stream().map(l -> l.isEmpty() ? "-" : String.format("%.2f/n=%d", median(l), l.size())).toArray()));
        assertTrue(m >= 18 && m <= 22, "median " + m);
        // 不受档位影响：各档（样本 ≥ 200）中位数与总体差 ≤ 3 格（中位数标准误约 0.6 格）
        for (List<Double> l : byTier) if (l.size() >= 200) assertEquals(m, median(l), 3, "tier median differs");
    }

    @Test
    void habitSpreadNarrows() throws Exception {
        double h = 0.3;
        ContentRegistry tight = PatchedRegistry.load("factions/null.json", o -> o.addProperty("habitSpread", h));
        double s = 0, s2 = 0;
        int n = 2000;
        for (int i = 0; i < n; i++) {
            long seed = 920_000 + i;
            double x = Math.log(UnitDraw.unit(tight, "soldier", Rng.seeded(seed), seed).drawn().get("free.roamRadius"));
            s += x;
            s2 += x * x;
        }
        double sd = Math.sqrt(s2 / n - (s / n) * (s / n));
        assertTrue(sd >= 0.9 * 0.5 * h && sd <= 1.1 * 0.5 * h, "log sd " + sd + " vs " + 0.5 * h);
    }

    @Test
    void appendedLast() {
        var nodes = java.util.Arrays.asList(GaitDraw.NODES);
        int at = nodes.indexOf("free");
        assertTrue(at >= 0, "free draw node missing");
        assertEquals(java.util.List.of("free", "realism", "idle", "ceremony", "splash", "glideStyle", "elytraSpear", "waitOut", "xbowHop", "windSmash"),
                nodes.subList(at, nodes.size()));
    }
}
