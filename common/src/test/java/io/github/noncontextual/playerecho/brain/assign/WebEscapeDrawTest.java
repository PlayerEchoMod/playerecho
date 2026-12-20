package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 脱网脱网做法的每兵习惯（0.8.6 第 6 项）：整条出兵链末尾追加 webEscape.*，之前的抽值逐项不变；同一兵种子不变时抽值不变 */
class WebEscapeDrawTest {
    @Test
    void appendsOnlyItsOwnKeys() {
        var reg = ContentRegistry.get();
        for (int seed = 0; seed < 50; seed++) {
            var base = HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed));
            var after = WebEscapeDraw.draw(base, seed);
            base.drawn().forEach((k, v) -> assertEquals(v, after.drawn().get(k), k));
            assertEquals(4, after.drawn().size() - base.drawn().size());
            for (String k : new String[]{"cut", "water", "pearl"}) assertTrue(after.profile().num("webEscape." + k, -1) > 0, k);
            double patience = after.profile().num("webEscape.patience", -1);
            assertTrue(patience >= 12 && patience <= 30, "patience " + patience);
            assertEquals(after.drawn(), WebEscapeDraw.draw(base, seed).drawn(), "同一种子同一抽值");
        }
    }

    @Test
    void bestBotTakesTheHabitCentres() {
        Rng.Centre.ON.set(true);
        try {
            var r = WebEscapeDraw.draw(HabitDraw.draw(ContentRegistry.get().unit("null", null), Rng.Centre.RNG), 7);
            assertEquals(0.6, r.profile().num("webEscape.cut", -1), 1e-9);
            assertEquals(0.25, r.profile().num("webEscape.water", -1), 1e-9);
            assertEquals(0.15, r.profile().num("webEscape.pearl", -1), 1e-9);
            assertEquals(20, r.profile().num("webEscape.patience", -1), 1e-9);
        } finally {
            Rng.Centre.ON.set(false);
        }
    }
}
