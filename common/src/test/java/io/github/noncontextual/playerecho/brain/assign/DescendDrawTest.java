package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** AC-DESC-3：下高处的每兵习惯（docs/DESCEND.md §5） */
class DescendDrawTest {
    private final ContentRegistry reg;
    private final ResolvedProfile legacy;
    private final Function<String, int[]> spec;

    DescendDrawTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
        legacy = reg.unit("null", null);
        spec = TierDistribution.skillSpec(reg);
    }

    @Test
    void orderIsPlackettLuceAndHesitateInRange() {
        int n = 4000;
        Map<String, Integer> first = new HashMap<>();
        Rng rng = Rng.seeded(11);
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = DescendDraw.draw(HabitDraw.draw(legacy, Rng.seeded(i), spec, i), rng);
            String o = r.profile().str("descend.order", "");
            String[] k = o.split(",");
            String[] sorted = k.clone();
            Arrays.sort(sorted);
            assertEquals(List.of("elytra", "pearl", "water", "wind"), List.of(sorted), o);
            first.merge(k[0], 1, Integer::sum);
            double h = r.profile().num("descend.hesitate", -1);
            assertTrue(h >= 10 && h <= 30 && h == Math.rint(h), "hesitate " + h);
            for (String a : new String[]{"pearlThrow", "windThrow", "place", "glide", "armorSwap"}) {
                double t = r.profile().num("tier." + a, -1);
                assertTrue(t >= 0 && t <= 3, a + " " + t);
            }
        }
        assertEquals(0.35, first.get("elytra") / (double) n, 0.03);
        assertEquals(0.30, first.get("pearl") / (double) n, 0.03);
        assertEquals(0.20, first.get("wind") / (double) n, 0.03);
        assertEquals(0.15, first.get("water") / (double) n, 0.03);
    }

    @Test
    void sameSeedSameResultAndOtherHabitsUntouched() {
        HabitDraw.Result base = HabitDraw.draw(legacy, Rng.seeded(42), spec, 42);
        HabitDraw.Result a = DescendDraw.draw(base, Rng.seeded(7)), b = DescendDraw.draw(HabitDraw.draw(legacy, Rng.seeded(42), spec, 42), Rng.seeded(7));
        assertEquals(a.drawn(), b.drawn());
        assertEquals(a.labels(), b.labels());
        // 已有的抽值（perUnit 叶子、1b 技能档位）逐项不变
        for (Map.Entry<String, Double> e : base.drawn().entrySet()) assertEquals(e.getValue(), a.drawn().get(e.getKey()), e.getKey());
        for (String k : base.drawn().keySet()) assertEquals(base.profile().num(k, -99), a.profile().num(k, -99), k);
    }

    /**
     * AC-WEIGHT-1 / 2：每兵 Plackett–Luce 顺序取第一个可用的 = 人群上按剩余权重归一（全都有、逐个拿掉一种，4,000 名兵，差 ≤ 4 个标准误）；
     * 失足自救的每兵权重 fallRescue.unit.* 都抽了、中位约等于基础权重
     */
    @Test
    void firstAvailableRenormalizes() {
        String[] ms = {"elytra", "pearl", "wind", "water"};
        double[] w = {0.35, 0.30, 0.20, 0.15};
        int n = 4000;
        String[] orders = new String[n];
        Rng rng = Rng.seeded(21);
        java.util.List<Double> ratio = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = DescendDraw.draw(HabitDraw.draw(legacy, Rng.seeded(1000 + i), spec, 1000 + i), rng);
            orders[i] = r.profile().str("descend.order", "");
            double u = r.profile().num("fallRescue.unit.water", -1), b = r.profile().num("fallRescue.w.water", -1);
            assertTrue(u > 0 && b > 0, "fallRescue.unit.water drawn");
            ratio.add(u / b);
        }
        java.util.Collections.sort(ratio);
        assertEquals(1.0, ratio.get(n / 2), 0.08, "per-unit multiplier median");
        for (int drop = -1; drop < ms.length; drop++) {
            int[] cnt = new int[ms.length];
            double sum = 0;
            for (int j = 0; j < ms.length; j++) if (j != drop) sum += w[j];
            for (String o : orders) {
                for (String k : o.split(",")) {
                    int j = java.util.Arrays.asList(ms).indexOf(k);
                    if (j == drop) continue;
                    cnt[j]++;
                    break;
                }
            }
            for (int j = 0; j < ms.length; j++) {
                double p = j == drop ? 0 : w[j] / sum, f = cnt[j] / (double) n, se = Math.sqrt(Math.max(p * (1 - p), 1e-12) / n);
                assertTrue(Math.abs(f - p) <= 4 * se + 1e-9, "drop " + drop + " " + ms[j] + " freq " + f + " vs " + p);
            }
        }
    }
}
