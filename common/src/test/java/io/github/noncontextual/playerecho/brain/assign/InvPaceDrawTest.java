package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import com.google.gson.JsonArray;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** S2-6 inv.stepGap：档 3 = 0；低档落在 armorSwap.clickGap − 1 的区间；自己一条流，加上它不改动已有习惯的抽值 */
class InvPaceDrawTest {
    private static JsonArray arr(int... v) {
        JsonArray a = new JsonArray();
        for (int x : v) a.add(x);
        return a;
    }

    @Test void tierMapsToTheClickGapRangeMinusOne() {
        JsonArray lo = arr(3, 2, 1, 0), hi = arr(5, 3, 2, 0);
        Rng rng = Rng.seeded(7);
        int[][] seen = new int[4][7];
        for (int i = 0; i < 4000; i++) for (int t = 0; t < 4; t++) seen[t][(int) InvPaceDraw.sample(lo, hi, t, rng)]++;
        assertEquals(4000, seen[3][0], "tier 3 is always one tick");
        for (int v : new int[]{3, 4, 5}) assertTrue(seen[0][v] > 1000, "tier 0 covers U{3..5} evenly, value " + v + " n=" + seen[0][v]);
        assertEquals(4000, seen[0][3] + seen[0][4] + seen[0][5]);
        assertEquals(4000, seen[2][1] + seen[2][2]);
        for (double x = 0; x <= 3; x += 0.25) {
            double v = InvPaceDraw.sample(lo, hi, x, rng);
            assertTrue(v >= 0 && v <= 5 && v == Math.floor(v), "integer within range at tier " + x);
        }
    }

    @Test void drawnLastOnItsOwnStreamWithoutMovingOtherHabits() {
        ContentRegistry reg = ContentRegistry.get();
        for (long seed = 0; seed < 50; seed++) {
            HabitDraw.Result h = HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), TierDistribution.skillSpec(reg), seed);
            HabitDraw.Result paced = InvPaceDraw.draw(h, seed);
            Map<String, Double> before = h.drawn(), after = paced.drawn();
            for (var e : before.entrySet()) assertEquals(e.getValue(), after.get(e.getKey()), "unchanged " + e.getKey());
            double gap = paced.profile().num("inv.stepGap", -1);
            assertEquals(gap, after.get("inv.stepGap").doubleValue());
            double tier = paced.profile().num("tier.armorSwap", 0);
            if (tier >= 3) assertEquals(0.0, gap);
            assertTrue(gap >= 0 && gap <= 5);
            assertTrue(paced.profile().num("inv.container.look", 0) >= 5 && paced.profile().num("inv.container.look", 0) <= 14, "every tier looks before it clicks");
            assertTrue(paced.profile().num("inv.container.click", 0) >= 2 && paced.profile().num("inv.container.leave", 0) >= 2);
            assertEquals(gap, InvPaceDraw.draw(h, seed).profile().num("inv.stepGap", -1), "reproducible per unit");
        }
    }
}
