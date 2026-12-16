package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AC-PARAM-6⑪（param_layers §4.1 表 AirEscape.begin，I5）：同档按 airEscape.* 归一，原来的 (1 + 档) / 4 乘数删除；异档时低档频率 = 0、用不了时落到下一档 */
class AirEscapeChooseTest {
    static final int N = 20_000;
    static final double Z = 4.89;

    @Test
    void sameTierByWeightOtherwiseTopTier() {
        Map<String, Double> m = new HashMap<>(Map.of("airEscape.glide", 0.6, "airEscape.pearl", 0.4, "tier.glide", 2.0, "tier.pearlThrow", 2.0));
        HabitView h = new HabitView() {
            public double num(String path, double fallback) {
                return m.getOrDefault(path, fallback);
            }

            public String str(String path, String fallback) {
                return fallback;
            }
        };
        SkillContext c = new SkillContext(new Snapshot(), null, null, h, Purpose.ESCAPE, Rng.seeded(3));
        int g = 0;
        for (int i = 0; i < N; i++) if (AirEscape.choose(c, true, true) == 0) g++;
        System.out.printf(java.util.Locale.ROOT, "AC-PARAM-6⑪ AirEscape glide: %.4f vs 0.6, n %d, z %.2f%n", g / (double) N, N, (g / (double) N - 0.6) / Math.sqrt(0.24 / N));
        assertEquals(0.6, g / (double) N, Z * Math.sqrt(0.24 / N), "同档：0.6 : 0.4");
        m.put("tier.pearlThrow", 3.0);
        for (int i = 0; i < 2000; i++) assertEquals(1, AirEscape.choose(c, true, true), "珍珠档 3 > 滑翔档 2");
        for (int i = 0; i < 2000; i++) assertEquals(0, AirEscape.choose(c, true, false), "珍珠用不了：落到滑翔");
        assertEquals(-1, AirEscape.choose(c, false, false));
    }
}
