package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.Dist;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-T3-1：档 3 = 完美体（误差 0、同 tick 1.0、失误 0、时机 = 机制下限、反应与转头不为 0）；同一事实只有一处 */
class Tier3TableTest {
    final ContentRegistry reg = ContentRegistry.get();

    static double fixed(ProfParams p, String key) {
        Dist d = p.dist(key);
        assertInstanceOf(Dist.Fixed.class, d, key + " must be a fixed value at tier 3");
        return ((Dist.Fixed) d).v();
    }

    @Test
    void maceTier3() {
        ProfParams p = reg.skill("mace").tier("3");
        for (String k : new String[]{"windThrow.pitchSd", "windThrow.deltaSd", "quickSwap.lungeClickEarly", "quickSwap.maceClickEarly"})
            assertEquals(0, p.num(k, -1), 0, k);
        assertEquals(1.0, p.num("quickSwap.maceSameTick", -1), 0);
        assertEquals(1.0, p.num("quickSwap.axeReachSameTick", -1), 0);
        String[][] minima = {{"windThrow.settle", "0"}, {"glide.openDelay", "1"}, {"firework.gap", "0"}, {"armorSwap.g", "1"}, {"armorSwap.clickGap", "1"},
                {"armorSwap.landDelay", "1"}, {"axeBreak.g", "1"}, {"pearlThrow.settle", "0"}};
        for (String[] m : minima) assertEquals(Double.parseDouble(m[1]), fixed(p, m[0]), 0, m[0]);
        ProfParams p2 = reg.skill("mace").tier("2");
        assertEquals(0.46, p2.num("quickSwap.lungeClickEarly", -1), 0, "ruling B: owner bad-state 13/28");
        assertEquals(0.21, p2.num("quickSwap.maceClickEarly", -1), 0, "ruling B: owner bad-state 14/68");
        assertEquals(0.97, p2.num("quickSwap.maceSameTick", -1), 0, "tier 2 = owner unchanged");
    }

    @Test
    void descendTier3AndSingleSource() {
        SkillDef d = reg.skill("descend");
        ProfParams p = d.tier("3");
        for (String k : new String[]{"wind.timingSd", "water.timingSd", "glide.flareSd"}) assertEquals(0, p.num(k, -1), 0, k);
        assertEquals(0, fixed(p, "pearl.settle"), 0);
        assertEquals(1, fixed(p, "pearl.airDelay"), 0);
        assertEquals(0, fixed(p, "water.pickupDelay"), 0);
        for (int t = 0; t <= 3; t++) {
            var own = d.json.getAsJsonObject("tiers").getAsJsonObject(String.valueOf(t));
            for (String k : new String[]{"glide.openDelay", "swap.clickGap", "swap.landDelay", "pearl.aimSdDeg", "wind.pitchSdDeg", "armorSwap.clickGap", "pearlThrow.aimSd"})
                assertFalse(own.has(k), "descend.json tier " + t + " still has its own " + k);
            ProfParams q = d.tier(String.valueOf(t)), m = reg.skill("mace").tier(String.valueOf(t));
            for (String k : new String[]{"glide.openDelay", "armorSwap.clickGap", "armorSwap.landDelay"}) assertEquals(m.dist(k), q.dist(k), k + " inherited");
            assertEquals(m.num("pearlThrow.aimSd", -1), q.num("pearlThrow.aimSd", -2), 0);
            assertEquals(m.num("windThrow.pitchSd", -1), q.num("windThrow.pitchSd", -2), 0);
        }
    }

    @Test
    void reactionAndAimAreNotInstant() {
        ProfParams r = reg.skill("reaction").tier("3");
        for (String k : new String[]{"simple", "judge"}) {
            var e = (Dist.ExGaussian) r.dist(k);
            assertTrue(e.mu() >= 1.5, k + " mu " + e.mu());
            assertTrue(e.lo() >= 1, k + " lower bound");
        }
        assertTrue(((Dist.ExGaussian) r.dist("judge")).sigma() >= 0.9, "AC-B1-6: judge sigma >= 0.9");
        ProfParams a = reg.skill("aim").tier("3");
        assertTrue(a.num("a", 0) > 0 && a.num("b", 0) > 0);
        assertEquals(0.15, reg.skill("aim").tier("2").num("sdAlong", -1), 0, "tier 2 sdAlong kept (0.12 regressed AC-P2-34, see TODO 6d)");
    }

    @Test
    void meleeTier3() {
        // 档 3 的同 tick 概率与每次举盾切斧概率独立；完全体由 tier.perfect 保留 1.0（CodexFindingsTest、AxeBreakLatchTest）
        assertEquals(0.85, ((Dist.Bernoulli) reg.skill("axeBreak").tier("3").dist("sameTickProb")).p(), 0);
        assertEquals(0, fixed(reg.skill("hitSelect").tier("3"), "offset"), 0);
        assertEquals(0, fixed(reg.skill("pCrit").tier("3"), "react"), 0);
        for (int t = 1; t <= 3; t++) {
            String tier = String.valueOf(t);
            assertEquals(java.util.Set.of("status"), reg.skill("windJump").json.getAsJsonObject("tiers").getAsJsonObject(tier).keySet());
            assertEquals(java.util.Set.of("status", "refill"), reg.skill("totemSwap").json.getAsJsonObject("tiers").getAsJsonObject(tier).keySet());
        }
    }
}
