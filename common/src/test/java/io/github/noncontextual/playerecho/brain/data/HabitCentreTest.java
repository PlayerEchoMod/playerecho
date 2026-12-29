package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** N1（UESC1216）：使用代价的参考值 = 这个习惯在 defaults.json 里人群分布的中心；中位偏好的 Bot 不扣，偏好 0 的扣满 */
class HabitCentreTest {
    private static HabitView bot(Map<String, Double> m) {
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

    @Test
    void zeroInflatedHabitsCentreOnTheirNonZeroPart() {
        HabitCentre c = new HabitCentre(null);
        assertEquals(0.5, c.num("escapePearl.use", -1), 1e-12, "Beta(2, 2) with 30% zeros");
        assertEquals(4 / 5.5, c.num("webPlay.use", -1), 1e-12, "Beta(4, 1.5) with 20% zeros");
        assertEquals(0.5, c.num("webPlay.gap", -1), 1e-12);
        assertEquals(5 / 7.0, c.num("chain.use", -1), 1e-12, "mace.draw.habits writes full paths");
        assertEquals(7, bot(Map.of("no.such.habit", 7.0)).num("no.such.habit", -1));
        assertEquals(7, new HabitCentre(bot(Map.of("no.such.habit", 7.0))).num("no.such.habit", -1), 1e-12, "no distribution: the bot's own value");
    }

    @Test
    void aMedianNetBotPaysNothingAndAZeroOnePaysTheFullCost() {
        double cost = NeedLayer.Table.get().prefCost();
        double mid = WeightedChoice.prefCost(0.73 * 0.5, 4 / 5.5 * 0.5, cost);
        assertEquals(0, mid, 0.02 * cost, "webPlay.use 0.73 × gap 0.5: about the centre");
        assertEquals(cost, WeightedChoice.prefCost(0, 4 / 5.5 * 0.5, cost), 1e-12);
        HabitView none = bot(Map.of("escapePearl.use", 0.0));
        assertEquals(0, none.num("escapePearl.use", -1));
        assertEquals(0.5, new HabitCentre(none).num("escapePearl.use", -1), 1e-12, "the reference ignores the bot's own draw");
    }
}
