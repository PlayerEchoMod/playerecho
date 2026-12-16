package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AD-tap（docs/SKILLS.md §4.7 AD-tap）：换向间隔的分布（不规则：变异系数 &gt; 0.3）、每兵参数在人群里的分散、会的兵的份额 */
class StrafeAdTapTest {
    static HabitView habit(double median, double sigma) {
        Map<String, Double> m = new HashMap<>(Map.of("strafe.adTap.median", median, "strafe.adTap.sigma", sigma));
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return m.getOrDefault(path, fallback);
            }

            @Override
            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    static double[] intervals(HabitView h, long seed, int n) {
        SkillContext c = new SkillContext(new Snapshot(), null, null, h, null, Rng.seeded(seed));
        double[] x = new double[n];
        for (int i = 0; i < n; i++) x[i] = Strafe.adInterval(c);
        return x;
    }

    static double mean(double[] x) {
        return Arrays.stream(x).average().orElse(0);
    }

    static double cv(double[] x) {
        double m = mean(x), v = Arrays.stream(x).map(a -> (a - m) * (a - m)).sum() / (x.length - 1);
        return Math.sqrt(v) / m;
    }

    @Test
    void intervalsAreShortAndIrregular() {
        double[] x = intervals(habit(4, 0.45), 1, 20_000);
        double min = Arrays.stream(x).min().orElse(0), max = Arrays.stream(x).max().orElse(0);
        System.out.printf("AD-tap intervals (median 4, sigma 0.45): mean %.2f cv %.2f range %.0f-%.0f%n", mean(x), cv(x), min, max);
        assertTrue(min >= Strafe.MIN_AD && max <= Strafe.MAX_AD);
        assertEquals(4.4, mean(x), 0.4);
        assertTrue(cv(x) > 0.3, "不规则");
        // 同一习惯参数下，平滑的兵（sigma 0.3）比乱的兵（0.6）规则
        assertTrue(cv(intervals(habit(4, 0.3), 2, 20_000)) < cv(intervals(habit(4, 0.6), 2, 20_000)));
    }

    @Test
    void populationDrawSpreadsHabit() {
        ResolvedProfile legacy = ContentRegistry.get().unit("null", null);
        int n = 1000, users = 0;
        double[] medians = new double[n];
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(i));
            if (r.profile().num("strafe.adTap.use", 0) >= 0.5) users++;
            medians[i] = mean(intervals(r.profile(), i, 400));
        }
        Arrays.sort(medians);
        System.out.printf("AD-tap users %d / %d; per-soldier mean interval q10/50/90 %.2f/%.2f/%.2f%n", users, n, medians[n / 10], medians[n / 2], medians[9 * n / 10]);
        assertEquals(0.28, users / (double) n, 0.04);
        assertTrue(medians[9 * n / 10] - medians[n / 10] > 1.5, "每兵的节奏不同");
    }
}
