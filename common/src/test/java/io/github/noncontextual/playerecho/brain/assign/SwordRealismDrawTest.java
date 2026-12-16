package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-REALISM-SWORD-1（design/sword_realism.md 拟真 R1 / R5）：每兵的击退占比与命中后起跳按设计分布抽、落在真人范围里；
 * 新叶子按路径各一条流，其余习惯逐项不变；最好的兵取 bestBot（验过的现状）；偏好表剑那一行按 knockShare 重分
 */
class SwordRealismDrawTest {
    static final int N = 3000;

    private static double q(double[] xs, double p) {
        return xs[(int) (p * (xs.length - 1))];
    }

    /** 抽 3000 名 NULL 士兵（整条出兵抽签链），看三项习惯的分位，对照设计分布（Beta(2.5, 1.2)、Beta(4, 3)、N(3.5, 0.5)）与 §1 的真人范围 */
    @Test
    void distributionsMatchDesignAndHumanRange() {
        ContentRegistry reg = ContentRegistry.get();
        double[] knock = new double[N], jump = new double[N], mu = new double[N], eff = new double[N];
        int[] delay = new int[Footwork_J_MAX + 1];
        Rng hit = Rng.seeded(99);
        for (int i = 0; i < N; i++) {
            long seed = 50_000 + i;
            ResolvedProfile p = UnitDraw.unit(reg, "soldier", Rng.seeded(seed), seed).profile();
            knock[i] = p.num("knockShare", Double.NaN);
            jump[i] = p.num("postHitJump.p", Double.NaN);
            mu[i] = p.num("postHitJump.mu", Double.NaN);
            Map<String, Double> w = p.prefs("engage", Map.of("weapon", "sword", "offhandShield", false));
            eff[i] = w.get("sprintHit") / (w.get("sprintHit") + w.get("critTiming"));
            for (int k = 0; k < 10; k++)
                delay[io.github.noncontextual.playerecho.brain.skill.melee.Footwork.jumpDelay(p, hit.nextGaussian())]++;
        }
        for (double[] a : new double[][]{knock, jump, mu, eff}) Arrays.sort(a);
        double below = Arrays.stream(knock).filter(x -> x < 0.3).count() / (double) N;
        double effBelow = Arrays.stream(eff).filter(x -> x < 0.3).count() / (double) N;
        System.out.printf(java.util.Locale.ROOT, "[AC-REALISM-SWORD-1] knockShare q05/q25/q50/q75/q95 %.3f/%.3f/%.3f/%.3f/%.3f mean %.3f <0.3 %.3f%n",
                q(knock, .05), q(knock, .25), q(knock, .5), q(knock, .75), q(knock, .95), Arrays.stream(knock).average().orElse(0), below);
        System.out.printf(java.util.Locale.ROOT, "[AC-REALISM-SWORD-1] effective sprintHit share (x prefsUnit) q05/q50/q95 %.3f/%.3f/%.3f <0.3 %.3f%n",
                q(eff, .05), q(eff, .5), q(eff, .95), effBelow);
        System.out.printf(java.util.Locale.ROOT, "[AC-REALISM-SWORD-1] postHitJump.p q05/q50/q95 %.3f/%.3f/%.3f mean %.3f | mu q05/q50/q95 %.2f/%.2f/%.2f | per-hit delay hist %s%n",
                q(jump, .05), q(jump, .5), q(jump, .95), Arrays.stream(jump).average().orElse(0), q(mu, .05), q(mu, .5), q(mu, .95), Arrays.toString(delay));
        // 设计分布（解析分位：Beta(2.5, 1.2) q05 0.271、q50 0.710、q95 0.965，P(< 0.3) 0.064；Beta(4, 3) q05 0.271、q50 0.578、q95 0.847；N(3.5, 0.5) q05 2.68、q95 4.32）
        assertEquals(0.271, q(knock, .05), 0.03);
        assertEquals(0.710, q(knock, .5), 0.03);
        assertEquals(0.965, q(knock, .95), 0.015);
        assertEquals(0.676, Arrays.stream(knock).average().orElse(0), 0.015);
        assertEquals(0.064, below, 0.02, "暴击型（< 0.3）");
        assertEquals(0.271, q(jump, .05), 0.03);
        assertEquals(0.578, q(jump, .5), 0.03);
        assertEquals(0.847, q(jump, .95), 0.03);
        assertEquals(2.68, q(mu, .05), 0.1);
        assertEquals(3.5, q(mu, .5), 0.06);
        assertEquals(4.32, q(mu, .95), 0.1);
        // 真人范围（sword_realism §1）：击退 6–75% / 暴击 0–81% → 5–95% 分位大致跨 0.25–0.95；命中后起跳 36–75%；起跳延迟众数 3–4
        assertTrue(q(knock, .05) <= 0.3 && q(knock, .95) >= 0.9, "击退占比的 5–95% 分位跨约 0.25–0.95");
        assertTrue(q(eff, .05) <= 0.3 && q(eff, .95) >= 0.9, "乘了每兵倍数后的实际份额同样跨这一段");
        assertTrue(q(jump, .25) >= 0.36 && q(jump, .75) <= 0.75, "命中后起跳的中间一半落在真人 36–75%");
        int mode = 0;
        for (int k = 1; k < delay.length; k++) if (delay[k] > delay[mode]) mode = k;
        assertTrue(mode == 3 || mode == 4, "每次起跳延迟的众数 3–4 tick: " + Arrays.toString(delay));
    }

    private static final int Footwork_J_MAX = io.github.noncontextual.playerecho.brain.skill.melee.Footwork.J_MAX;

    /** 新叶子 knockShare、postHitJump.* 按路径各一条流：去掉它们的对照树里，其余习惯与档位逐项不变 */
    @Test
    void newLeavesLeaveOtherHabitsUnchanged() {
        ResolvedProfile legacy = ContentRegistry.get().unit("null", null);
        var spec = TierDistribution.skillSpec(ContentRegistry.get());
        com.google.gson.JsonObject before = legacy.habitTree().deepCopy();
        before.remove("knockShare");
        before.remove("postHitJump");
        for (long seed = 0; seed < 300; seed++) {
            var now = new TreeMap<>(HabitDraw.draw(legacy, Rng.seeded(seed), spec, seed).drawn());
            var was = new TreeMap<>(HabitDraw.draw(legacy.withHabits(before), Rng.seeded(seed), spec, seed).drawn());
            assertNotNull(now.remove("knockShare"));
            assertNotNull(now.remove("postHitJump.p"));
            assertNotNull(now.remove("postHitJump.mu"));
            assertEquals(was, now, "seed " + seed);
        }
    }

    /** 最好的兵（GameTest bestBot）取 bestBot：knockShare 0.7、postHitJump.p 0、mu 3.5（= E3 原先的全体值）；评测台档 3 一方钉同样的值 */
    @Test
    void bestBotKeepsValidatedTier3() {
        ContentRegistry reg = ContentRegistry.get();
        boolean was = UnitDraw.bestBotForTests;
        UnitDraw.bestBotForTests = true;
        try {
            ResolvedProfile p = UnitDraw.unit(reg, "soldier", Rng.seeded(3), 3).profile();
            assertEquals(0.7, p.num("knockShare", -1), 0.0);
            assertEquals(0.0, p.num("postHitJump.p", -1), 0.0);
            assertEquals(3.5, p.num("postHitJump.mu", -1), 0.0);
        } finally {
            UnitDraw.bestBotForTests = was;
        }
        assertEquals(Map.of("knockShare", 0.7, "postHitJump.p", 0.0, "postHitJump.mu", 3.5, "blast.shieldPref", 0.2,
                "webPlay.use", 1.0, "webPlay.hit", 1.0, "webPlay.gap", 1.0, "webPlay.cooldown", 140.0, "shield.maxHold", 60.0, "bow.meleeWithin", 7.0), HabitDraw.bestBotPins(reg.unit(ContentRegistry.NULL, "soldier")));
    }

    /** 剑、副手不是盾那一行：sprintHit : critTiming = p : 1 − p，和不变；p = 0.7（最好的兵）时逐位等于表；别的行与斧不动 */
    @Test
    void engagePrefsFollowKnockShare() {
        ResolvedProfile p = HabitDraw.draw(ContentRegistry.get().unit("null", null), Rng.seeded(1)).profile();
        Map<String, Object> sword = Map.of("weapon", "sword", "offhandShield", false);
        p.override("knockShare", 0.7);
        Map<String, Double> w = p.prefs("engage", sword);
        assertEquals(0.7, w.get("sprintHit"), 0.0, "钉 0.7 = 表里的数，逐位");
        assertEquals(0.3, w.get("critTiming"), 0.0);
        p.override("knockShare", 0.2);
        w = p.prefs("engage", sword);
        assertEquals(0.2, w.get("sprintHit"), 1e-12);
        assertEquals(0.8, w.get("critTiming"), 1e-12);
        assertEquals(2.0, w.get("tradeHit"), 0.0, "其余项照表");
        Map<String, Double> shield = p.prefs("engage", Map.of("weapon", "sword", "offhandShield", true));
        assertEquals(0.4, shield.get("sprintHit"), 0.0, "副手带盾：不套剑那一行，也不重分");
        Map<String, Double> axe = p.prefs("engage", Map.of("weapon", "axe", "offhandShield", false));
        assertEquals(0.6, axe.get("critTiming"), 0.0, "斧不动");
    }
}
