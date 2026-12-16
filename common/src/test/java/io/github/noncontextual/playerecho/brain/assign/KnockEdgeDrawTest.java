package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * R4-10 击退流的触及边缘 knock.edge（按 tier.sprintReset 的档）、等待余量 knock.waitMargin、暴击流换边概率 crit.sideSwitchP 的抽签：
 * 每档中心与范围、浮点档插值、最好的兵取档 3 中心、整条出兵链抽出来的都在设计范围内、加它不改别的习惯的抽值
 */
class KnockEdgeDrawTest {
    private static final double[][] TIERS = {{2.4, 2.0, 2.9}, {2.6, 2.3, 2.95}, {2.75, 2.5, 3.0}, {2.9, 2.75, 3.0}};

    private static HabitDraw.Result at(double tier) {
        ResolvedProfile p = ContentRegistry.get().unit("null", null);
        JsonObject tree = p.habitTree();
        JsonObject t = new JsonObject();
        t.addProperty("sprintReset", tier);
        tree.add("tier", t);
        return new HabitDraw.Result(p.withHabits(tree), Map.of(), Map.of());
    }

    @Test
    void eachTierCentresAndStaysInItsRange() {
        for (int tier = 0; tier < 4; tier++) {
            int n = 2000;
            double sum = 0;
            for (long seed = 0; seed < n; seed++) {
                double v = KnockEdgeDraw.draw(at(tier), seed).profile().num("knock.edge", Double.NaN);
                assertTrue(v >= TIERS[tier][1] - 1e-9 && v <= TIERS[tier][2] + 1e-9, "tier " + tier + " edge " + v);
                sum += v;
            }
            assertEquals(TIERS[tier][0], sum / n, 0.02, "tier " + tier + " mean");
        }
    }

    @Test
    void fractionalTierInterpolates() {
        JsonArray byTier = ContentRegistry.get().unit("null", null).habitTree().getAsJsonObject("knock").getAsJsonObject("edge").getAsJsonArray("byTier");
        JsonObject s = KnockEdgeDraw.spec(byTier, 2.5);
        assertEquals(2.825, s.get("mu").getAsDouble(), 1e-9);
        assertEquals(0.075, s.get("sd").getAsDouble(), 1e-9);
        assertEquals(2.625, s.get("lo").getAsDouble(), 1e-9);
        assertEquals(3.0, s.get("hi").getAsDouble(), 1e-9);
        assertEquals(2.9, KnockEdgeDraw.spec(byTier, 7).get("mu").getAsDouble(), 1e-9, "截到最高档");
    }

    @Test
    void bestBotTakesTheTierCentre() {
        Rng.Centre.ON.set(true);
        try {
            assertEquals(2.9, KnockEdgeDraw.draw(at(3), 1).profile().num("knock.edge", Double.NaN), 1e-9);
            assertEquals(2.4, KnockEdgeDraw.draw(at(0), 1).profile().num("knock.edge", Double.NaN), 1e-9);
        } finally {
            Rng.Centre.ON.set(false);
        }
    }

    @Test
    void wholeUnitChainDrawsAllThreeWithinTheDesign() {
        ContentRegistry reg = ContentRegistry.get();
        double margin = 0, side = 0;
        int n = 300;
        for (long seed = 0; seed < n; seed++) {
            HabitDraw.Result r = UnitDraw.unit(reg, "soldier", Rng.seeded(seed), seed);
            double edge = r.profile().num("knock.edge", Double.NaN), m = r.profile().num("knock.waitMargin", Double.NaN), p = r.profile().num("crit.sideSwitchP", Double.NaN);
            assertTrue(edge >= 2.0 && edge <= 3.0, "edge " + edge);
            assertTrue(m >= 0.3 && m <= 0.6, "waitMargin " + m);
            assertTrue(p > 0 && p < 1, "sideSwitchP " + p);
            assertTrue(edge + m > 2.3, "等待圈在边缘外");
            margin += m;
            side += p;
        }
        assertEquals(0.45, margin / n, 0.03, "U(0.3, 0.6)");
        assertEquals(4 / 5.5, side / n, 0.04, "Beta(4, 1.5) 均值约 0.73");
    }

    @Test
    void ownStreamLeavesEveryOtherDrawUnchanged() {
        ContentRegistry reg = ContentRegistry.get();
        for (long seed = 0; seed < 50; seed++) {
            HabitDraw.Result h = HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), TierDistribution.skillSpec(reg), seed);
            HabitDraw.Result k = KnockEdgeDraw.draw(h, seed);
            for (Map.Entry<String, Double> e : h.drawn().entrySet())
                if (!e.getKey().equals("knock.edge")) assertEquals(e.getValue(), k.drawn().get(e.getKey()), e.getKey());
            assertTrue(k.drawn().containsKey("knock.edge"));
        }
    }
}
