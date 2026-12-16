package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import io.github.noncontextual.playerecho.brain.skill.melee.SprintHit;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** §8.6 perUnit 习惯：每兵抽一次、同种子可复现、兵与兵不同；尾段计划的总体分布对照 fit §2 */
class HabitDrawTest {
    private final ResolvedProfile legacy;

    HabitDrawTest() throws Exception {
        legacy = ContentRegistry.load(ContentRegistry.classpath()).unit("null", null);
    }

    @Test
    void drawsEveryPerUnitLeafOnceAndReproducibly() {
        HabitDraw.Result a = HabitDraw.draw(legacy, Rng.seeded(5)), b = HabitDraw.draw(legacy, Rng.seeded(5)), c = HabitDraw.draw(legacy, Rng.seeded(6));
        assertEquals(a.drawn(), b.drawn(), "同种子同结果");
        assertNotEquals(a.drawn(), c.drawn(), "两名兵同一档案，抽值不同");
        for (String k : new String[]{"tap.noResetRate", "tap.sShare", "tap.releaseOnset.scale", "tap.releaseTicks.mu"}) {
            assertTrue(a.drawn().containsKey(k), k);
        }
        ResolvedProfile p = a.profile();
        assertEquals(a.drawn().get("tap.noResetRate"), p.num("tap.noResetRate", -1), "叶子换成抽到的值");
        Dist rel = p.dist("tap.releaseTicks");
        assertInstanceOf(Dist.ExGaussian.class, rel);
        assertEquals(Math.max(0, a.drawn().get("tap.releaseTicks.mu")), ((Dist.ExGaussian) rel).mu(), 1e-12, "μ 下限 0");
        assertTrue(legacy.num("tap.noResetRate", -1) < 0, "没抽之前读不到数");
        assertEquals("[null, defaults]", legacy.chain.toString());
    }

    /**
     * 底子 55 : 35 : 10 抽一次、存进兵的数据；NULL 下限 1 用重抽（param_layers §2.1，0.8.3 起取代 §8.6 过渡的"截到 [assignMin, maxTier]"，原断言
     * tierShift −1 的技能 P(档 ≥ 1) ≈ 0.48、P(档 ≥ 2) ≈ 0.1375 是不加下限的口径）：hitSelect 档 2 份额 = 0.1375 / 0.48；叶子可被强制（AC-1b-15）
     */
    @Test
    void tierDrawFollowsPyramidAndShift() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        var spec = TierDistribution.skillSpec(reg);
        int n = 10_000;
        int[] base = new int[4];
        int hs2 = 0, kr3 = 0;
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = HabitDraw.draw(legacy, Rng.seeded(17_000 + i), spec, 17_000 + i);
            base[r.drawn().get("tier.base").intValue()]++;
            assertEquals(r.drawn().get("tier.base"), r.profile().num("tier.base", -1), 0, "tier.base stored (I3)");
            int hs = (int) r.profile().num("tier.hitSelect", -1), kr = (int) r.profile().num("tier.keepRange", -1);
            assertTrue(hs >= 1 && hs <= 3 && kr >= 1 && kr <= 3);
            if (hs >= 2) hs2++;
            if (kr >= 3) kr3++;
        }
        assertEquals(0.55, base[1] / (double) n, 0.015);
        assertEquals(0.35, base[2] / (double) n, 0.015);
        assertEquals(0.10, base[3] / (double) n, 0.015);
        assertEquals(0.1375 / 0.48, hs2 / (double) n, 0.02, "hitSelect P(档 ≥ 2) after redraw");
        // keepRange（shift 0）：P(3) = (0.35 × 0.15 + 0.10 × 0.85) / 0.9175
        assertEquals((0.35 * 0.15 + 0.10 * 0.85) / 0.9175, kr3 / (double) n, 0.02, "keepRange P(档 3) after redraw");
        HabitDraw.Result r = HabitDraw.draw(legacy, Rng.seeded(1), spec, 1);
        r.profile().override("tier.pCrit", 3);
        assertEquals(3, r.profile().num("tier.pCrit", -1), "/playerecho unit <兵> habit 可强制");
        assertEquals(-1, HabitDraw.draw(legacy, Rng.seeded(1)).profile().num("tier.pCrit", -1), "不走继承链不抽档位");
    }

    /** AC-C6-10：回血习惯每兵抽，类别型写回类别名；AC-EAT-MOVE-1：3000 名兵的走法与 heal.jump 份额；AC-MEND-KITE-1：mend.kiteJump 份额 */
    @Test
    void healHabitsArePerUnit() {
        int n = 3000, back = 0, strafe = 0, none = 0, toward = 0, jump = 0, kiteJump = 0;
        double sum = 0;
        Rng rng = Rng.seeded(21);
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = HabitDraw.draw(legacy, rng);
            ResolvedProfile p = r.profile();
            double e = p.num("healAt.enter", -1), x = p.num("healAt.exit", -1);
            assertTrue(e >= 10 && e <= 14, "enter " + e);
            assertTrue(x >= 14.5 && x <= 18 && x > e, "exit " + x);
            sum += e;
            String move = p.str("heal.moveWhileEating", null), facing = p.str("heal.facing", null);
            assertEquals(move, r.labels().get("heal.moveWhileEating"));
            switch (move) {
                case "back" -> back++;
                case "strafe" -> strafe++;
                case "none" -> none++;
                default -> fail(move);
            }
            if (facing.equals("toward")) toward++;
            else assertEquals("away", facing);
            String j = p.str("heal.jump", null);
            if (j.equals("true")) jump++;
            else assertEquals("false", j);
            String k = p.str("mend.kiteJump", null);
            if (k.equals("true")) kiteJump++;
            else assertEquals("false", k);
        }
        // 作者 11-04「低于 10 生命值就开吃」：N(11, 1.5) 夹到 [10, 14]，均值 ≈ 11.21（约 1/4 正好在 10）
        assertEquals(11.21, sum / n, 0.3);
        // 现值（0.9.2 第二批 E1，AC-EAT-MOVE-1；原 0.55 / 0.15 / 0.3，AC-PA-2③）
        assertEquals(0.35, back / (double) n, 0.03);
        assertEquals(0.55, strafe / (double) n, 0.03);
        assertEquals(0.10, none / (double) n, 0.02);
        assertEquals(0.7, jump / (double) n, 0.03);
        assertEquals(0.4, toward / (double) n, 0.04);
        assertEquals(0.6, kiteJump / (double) n, 0.035, "mend.kiteJump（AC-MEND-KITE-1）");
        assertEquals(HabitDraw.draw(legacy, Rng.seeded(3)).labels(), HabitDraw.draw(legacy, Rng.seeded(3)).labels(), "同种子同结果");
    }

    /** 2000 名兵 × 每兵 20 次命中：重置时刻（onset + dur）的中位、恰好 2 tick 的占比、不重置率 */
    @Test
    void tailPlansMatchHumanRange() {
        int bots = 2000, hits = 20;
        int[] at = new int[bots * hits];
        int n = 0, two = 0, none = 0, total = 0;
        Rng rng = Rng.seeded(11);
        for (int i = 0; i < bots; i++) {
            ResolvedProfile p = HabitDraw.draw(legacy, rng).profile();
            for (int h = 0; h < hits; h++) {
                SprintHit.Plan plan = SprintHit.plan(p, rng);
                total++;
                if (plan.noReset()) {
                    none++;
                    continue;
                }
                at[n++] = plan.resprintAt();
                if (plan.resprintAt() == 2) two++;
            }
        }
        int[] s = Arrays.copyOf(at, n);
        Arrays.sort(s);
        int median = s[n / 2];
        assertTrue(median >= 7 && median <= 13, "真人重新疾跑中位 9–13（服务端标志晚 0–1 tick），median=" + median);
        assertTrue(two / (double) total < 0.15, "恰好 2 tick 的占比 " + two / (double) total);
        assertEquals(0.22, none / (double) total, 0.02, "Beta(1.9, 6.6) 均值 0.22");
    }

    /** AC-C7-13：归队停顿每兵抽，[0, 20] 整数、均值约 10；同种子同结果 */
    @Test
    void regroupDelayPerUnit() {
        double sum = 0;
        int n = 2000;
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = HabitDraw.draw(legacy, Rng.seeded(7000 + i));
            double d = r.profile().num("regroup.delay", -1);
            assertEquals(r.drawn().get("regroup.delay"), d);
            assertTrue(d >= 0 && d <= 20 && d == Math.rint(d), "regroup.delay " + d);
            sum += d;
        }
        assertEquals(10, sum / n, 0.5);
        assertEquals(HabitDraw.draw(legacy, Rng.seeded(3)).drawn().get("regroup.delay"), HabitDraw.draw(legacy, Rng.seeded(3)).drawn().get("regroup.delay"));
        assertEquals(2.5, legacy.num("regroup.followRadius", -1));
    }

    /** AC-B1-8：副手习惯的临时抽取；aim / reaction 档按金字塔抽、没有档 0（assignMin 1） */
    @Test
    void offhandHabitAndPerceptionTiers() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        var spec = TierDistribution.skillSpec(reg);
        int n = 2000, shield = 0, totem = 0, mixed = 0;
        Rng rng = Rng.seeded(31);
        for (int i = 0; i < n; i++) {
            ResolvedProfile p = HabitDraw.draw(legacy, rng, spec, i).profile();
            switch (p.str("offhand.default", "?")) {
                case "shield" -> shield++;
                case "totem" -> totem++;
                case "mixed" -> mixed++;
                default -> fail(p.str("offhand.default", "?"));
            }
            double at = p.num("offhand.totemAt", -1);
            assertTrue(at >= 5 && at <= 12, "totemAt " + at);
            int a = (int) p.num("tier.aim", -1), r = (int) p.num("tier.reaction", -1);
            assertTrue(a >= 1 && a <= 3 && r >= 1 && r <= 3, "aim " + a + " reaction " + r);
            double sp = p.num("aim.speed", -1), s = p.num("aim.sensitivity", -1);
            assertTrue(sp > 0 && s >= 0.3 && s <= 0.6);
        }
        // null.json 12-10：全阵营副手 totem 0.8 / shield 0.1 / mixed 0.1
        assertEquals(0.1, shield / (double) n, 0.03);
        assertEquals(0.8, totem / (double) n, 0.03);
        assertEquals(0.1, mixed / (double) n, 0.03);
    }

    /** AC-MEND-KITE-1：新加的 perUnit mend.kiteJump 按路径一条独立随机流（HabitDraw.stream），其余习惯与档位逐项不变（对照树 = 没有这片叶子） */
    @Test
    void appendedHabitDrawsLeaveOthersUnchanged() {
        var spec = TierDistribution.skillSpec(ContentRegistry.get());
        com.google.gson.JsonObject before = legacy.habitTree().deepCopy();
        before.remove("mend");
        com.google.gson.JsonObject heal = before.getAsJsonObject("heal");
        heal.addProperty("jump", false);
        heal.remove("strafeBack");
        heal.getAsJsonObject("moveWhileEating").add("perUnit", com.google.gson.JsonParser.parseString(
                "{\"dist\": \"categorical\", \"p\": {\"back\": 0.55, \"strafe\": 0.15, \"none\": 0.3}}"));
        java.util.Set<String> changed = java.util.Set.of("heal.moveWhileEating", "heal.jump");
        for (long seed = 0; seed < 500; seed++) {
            HabitDraw.Result now = HabitDraw.draw(legacy, Rng.seeded(seed), spec, seed);
            HabitDraw.Result was = HabitDraw.draw(legacy.withHabits(before), Rng.seeded(seed), spec, seed);
            var a = new java.util.TreeMap<>(now.drawn());
            var la = new java.util.TreeMap<>(now.labels());
            assertNotNull(a.remove("mend.kiteJump"));
            assertNotNull(la.remove("mend.kiteJump"));
            var b = new java.util.TreeMap<>(was.drawn());
            var lb = new java.util.TreeMap<>(was.labels());
            a.keySet().removeAll(changed);
            la.keySet().removeAll(changed);
            b.keySet().removeAll(changed);
            lb.keySet().removeAll(changed);
            assertEquals(b, a, "seed " + seed);
            assertEquals(lb, la, "seed " + seed);
        }
    }
    /** AC-BREACH-SWAP-1：新加的 perUnit breachSwap.use（伯努利 0.85）按路径一条独立随机流，其余习惯与档位逐项不变（对照树 = 没有这片叶子） */
    @Test
    void breachSwapDrawLeavesOthersUnchanged() {
        var spec = TierDistribution.skillSpec(ContentRegistry.get());
        com.google.gson.JsonObject before = legacy.habitTree().deepCopy();
        before.remove("breachSwap");
        int n = 0, yes = 0;
        for (long seed = 0; seed < 500; seed++) {
            HabitDraw.Result now = HabitDraw.draw(legacy, Rng.seeded(seed), spec, seed);
            HabitDraw.Result was = HabitDraw.draw(legacy.withHabits(before), Rng.seeded(seed), spec, seed);
            var a = new java.util.TreeMap<>(now.drawn());
            Double use = a.remove("breachSwap.use");
            assertNotNull(use);
            assertTrue(use == 0 || use == 1, "breachSwap.use " + use);
            n++;
            if (use == 1) yes++;
            assertEquals(new java.util.TreeMap<>(was.drawn()), a, "seed " + seed);
            assertEquals(new java.util.TreeMap<>(was.labels()), new java.util.TreeMap<>(now.labels()), "seed " + seed);
        }
        assertEquals(0.85, yes / (double) n, 0.05, "breachSwap.use 份额");
    }

    /** 0.9.4 F7：maceShield.use（伯努利 0.8）加入后其余习惯逐项不变 */
    @Test
    void maceShieldDrawLeavesOthersUnchanged() {
        var spec = TierDistribution.skillSpec(ContentRegistry.get());
        com.google.gson.JsonObject before = legacy.habitTree().deepCopy();
        before.remove("maceShield");
        int n = 0, yes = 0;
        for (long seed = 0; seed < 500; seed++) {
            HabitDraw.Result now = HabitDraw.draw(legacy, Rng.seeded(seed), spec, seed);
            HabitDraw.Result was = HabitDraw.draw(legacy.withHabits(before), Rng.seeded(seed), spec, seed);
            var a = new java.util.TreeMap<>(now.drawn());
            Double use = a.remove("maceShield.use");
            assertNotNull(use);
            assertTrue(use == 0 || use == 1, "maceShield.use " + use);
            n++;
            if (use == 1) yes++;
            assertEquals(new java.util.TreeMap<>(was.drawn()), a, "seed " + seed);
        }
        assertEquals(0.8, yes / (double) n, 0.05, "maceShield.use 份额");
    }

    /** 0.9.4 F8：锤战抽签链去掉 stun.use、末尾加 stunSlam.use（伯努利 0.85）后，其余锤战习惯逐项不变（按路径一条流） */
    @Test
    void stunSlamDrawLeavesOtherMaceHabitsUnchanged() {
        var spec = TierDistribution.skillSpec(ContentRegistry.get());
        var base = HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7), spec, 7).profile();
        com.google.gson.JsonObject old = base.habitTree().deepCopy();
        var habits = old.getAsJsonObject("mace").getAsJsonObject("draw").getAsJsonObject("habits");
        habits.remove("stunSlam.use");
        com.google.gson.JsonObject beta = new com.google.gson.JsonObject();
        beta.addProperty("dist", "beta");
        beta.addProperty("a", 4);
        beta.addProperty("b", 2);
        habits.add("stun.use", beta);
        int n = 0, yes = 0;
        for (long seed = 0; seed < 300; seed++) {
            var now = new java.util.TreeMap<>(MaceDraw.draw(new HabitDraw.Result(base, java.util.Map.of(), java.util.Map.of()), Rng.seeded(seed)).drawn());
            var was = new java.util.TreeMap<>(MaceDraw.draw(new HabitDraw.Result(base.withHabits(old), java.util.Map.of(), java.util.Map.of()), Rng.seeded(seed)).drawn());
            Double use = now.remove("stunSlam.use");
            assertNotNull(use);
            assertNotNull(was.remove("stun.use"));
            n++;
            if (use == 1) yes++;
            assertEquals(was, now, "seed " + seed);
        }
        assertEquals(0.85, yes / (double) n, 0.06, "stunSlam.use 份额");
    }
}
