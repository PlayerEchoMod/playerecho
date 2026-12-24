package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import org.junit.jupiter.api.Test;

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

    /** descend.order（每兵做法顺序）12-16 删掉：下高处的做法归 Descents + RouteScorer，只剩 hesitate 与各原子的档 */
    @Test
    void hesitateInRangeAndNoOrderIsDrawn() {
        Rng rng = Rng.seeded(11);
        for (int i = 0; i < 400; i++) {
            HabitDraw.Result r = DescendDraw.draw(HabitDraw.draw(legacy, Rng.seeded(i), spec, i), rng);
            assertEquals("", r.profile().str("descend.order", ""), "descend.order is retired");
            double h = r.profile().num("descend.hesitate", -1);
            assertTrue(h >= 10 && h <= 30 && h == Math.rint(h), "hesitate " + h);
            for (String a : new String[]{"pearlThrow", "windThrow", "place", "glide", "armorSwap"}) {
                double t = r.profile().num("tier." + a, -1);
                assertTrue(t >= 0 && t <= 3, a + " " + t);
            }
        }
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

    /** AC-WEIGHT-1：失足自救的每兵权重 fallRescue.unit.* 都抽了、中位约等于基础权重 */
    @Test
    void fallRescueUnitMultipliersAreDrawn() {
        int n = 4000;
        Rng rng = Rng.seeded(21);
        java.util.List<Double> ratio = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = DescendDraw.draw(HabitDraw.draw(legacy, Rng.seeded(1000 + i), spec, 1000 + i), rng);
            double u = r.profile().num("fallRescue.unit.water", -1), b = r.profile().num("fallRescue.w.water", -1);
            assertTrue(u > 0 && b > 0, "fallRescue.unit.water drawn");
            ratio.add(u / b);
        }
        java.util.Collections.sort(ratio);
        assertEquals(1.0, ratio.get(n / 2), 0.08, "per-unit multiplier median");
    }
}
