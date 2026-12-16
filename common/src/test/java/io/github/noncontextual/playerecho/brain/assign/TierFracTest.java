package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AC-FSK-1：档内小数在全部抽签之后单独抽；整数部分与其余习惯逐项不变，小数 ~ U[0, 1)，maxTier 不加，NULL 仍 ≥ 1 */
class TierFracTest {
    private static final int N = 2000;

    private static HabitDraw.Result soldier(ContentRegistry reg, long seed) {
        return ChoiceDraw.draw(CrowdDraw.draw(GaitDraw.draw(DescendDraw.draw(HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), TierDistribution.skillSpec(reg), seed),
                Rng.seeded(seed ^ DescendDraw.SEED)), Rng.seeded(seed ^ GaitDraw.SEED)), Rng.seeded(seed ^ CrowdDraw.SEED)), seed);
    }

    private static HabitDraw.Result mace(ContentRegistry reg, long seed) {
        return ChoiceDraw.draw(MaceDraw.draw(GaitDraw.draw(DescendDraw.draw(HabitDraw.draw(reg.unit("null", "wraith"), Rng.seeded(seed), TierDistribution.skillSpec(reg), seed),
                Rng.seeded(seed ^ DescendDraw.SEED)), Rng.seeded(seed ^ GaitDraw.SEED)), Rng.seeded(seed ^ MaceDraw.SEED)), seed);
    }

    private interface Chain { HabitDraw.Result draw(ContentRegistry reg, long seed); }

    private static void check(Chain chain, boolean nullFloor, String name) {
        ContentRegistry reg = ContentRegistry.get();
        var maxTier = TierFrac.maxTier(reg);
        int[] bins = new int[10];
        int total = 0;
        for (long seed = 0; seed < N; seed++) {
            HabitDraw.Result base = chain.draw(reg, seed);
            HabitDraw.Result f = TierFrac.apply(base, seed, maxTier, false);
            assertEquals(f.drawn(), TierFrac.apply(base, seed, maxTier, false).drawn(), name + " reproducible");
            JsonObject raw = base.profile().habitTree(), out = f.profile().habitTree();
            JsonObject rt = raw.getAsJsonObject("tier"), ot = out.getAsJsonObject("tier");
            for (Map.Entry<String, JsonElement> e : rt.entrySet()) {
                if (!e.getValue().isJsonPrimitive() || !e.getValue().getAsJsonPrimitive().isNumber()) continue;
                String k = e.getKey();
                double r = e.getValue().getAsDouble(), v = ot.get(k).getAsDouble();
                assertEquals(Math.floor(r), Math.floor(v), 0, name + " seed " + seed + " tier." + k + " integer part");
                double u = v - Math.floor(v);
                assertTrue(u >= 0 && u < 1, name + " fraction " + u);
                if (k.equals("base") || r >= maxTier.applyAsInt(k)) assertEquals(r, v, 0, name + " tier." + k + " must stay integer");
                else {
                    bins[(int) (u * 10)]++;
                    total++;
                }
                if (nullFloor) assertTrue(v >= 1.0, name + " NULL tier." + k + " = " + v);
            }
            raw.remove("tier");
            out.remove("tier");
            assertEquals(raw, out, name + " seed " + seed + " habits other than tier.* changed");
            for (Map.Entry<String, Double> e : base.drawn().entrySet())
                if (!e.getKey().startsWith("tier.")) assertEquals(e.getValue(), f.drawn().get(e.getKey()), name + " " + e.getKey());
        }
        double se = Math.sqrt(0.1 * 0.9 / total);
        for (int b = 0; b < 10; b++) assertEquals(0.1, bins[b] / (double) total, 4 * se, name + " bin " + b + " " + bins[b] + "/" + total);
        System.out.printf("AC-FSK-1 %s: %d fractional keys over %d units, bins %s%n", name, total, N, java.util.Arrays.toString(bins));
    }

    @Test
    void nullSoldier() {
        check(TierFracTest::soldier, true, "legacy NULL");
    }

    @Test
    void nullCommanderMace() {
        check(TierFracTest::mace, true, "mace NULL");
    }

    @Test
    void nonNullSoldier() {
        check(TierFracTest::soldier, false, "legacy");
    }

    /**
     * 锤空战原子改 add +2 后（param_layers I1，AI 助手 10-31 改判据，不是放宽；原断言"锤兵空战原子恒为 3.0"）：整数档为 2 的带小数、为 3 的不带；
     * 两种都要出现（证明测到了东西）
     */
    @Test
    void maceAirAtomsFractionOnlyBelowTop() {
        ContentRegistry reg = ContentRegistry.get();
        int two = 0, three = 0;
        for (long seed = 0; seed < 500; seed++) {
            HabitDraw.Result f = TierFrac.apply(mace(reg, seed), seed, TierFrac.maxTier(reg), false);
            for (String a : new String[]{"maceSmash", "windThrow", "glide", "firework", "armorSwap", "quickSwap", "axeBreak", "pearlThrow", "spearStab", "maceDefence"}) {
                double v = f.profile().num("tier." + a, -1);
                if (v >= 3) {
                    assertEquals(3.0, v, 0, "seed " + seed + " tier." + a);
                    three++;
                } else {
                    assertTrue(v >= 2 && v < 3 && v != 2.0, "seed " + seed + " tier." + a + " = " + v);
                    two++;
                }
            }
        }
        assertTrue(two > 0 && three > 0, two + " / " + three);
    }

    /** ⑤ 往键表里加一个假键，其他键的小数逐项不变 */
    @Test
    void addingAKeyLeavesOtherFractions() {
        ContentRegistry reg = ContentRegistry.get();
        var maxTier = TierFrac.maxTier(reg);
        for (long seed = 0; seed < 200; seed++) {
            HabitDraw.Result base = soldier(reg, seed);
            JsonObject tree = base.profile().habitTree();
            tree.getAsJsonObject("tier").add("zzFake", new JsonPrimitive(1));
            HabitDraw.Result extra = new HabitDraw.Result(base.profile().withHabits(tree), base.drawn(), base.labels());
            JsonObject a = TierFrac.apply(base, seed, maxTier, false).profile().habitTree().getAsJsonObject("tier");
            JsonObject b = TierFrac.apply(extra, seed, maxTier, false).profile().habitTree().getAsJsonObject("tier");
            for (Map.Entry<String, JsonElement> e : a.entrySet()) if (e.getValue().isJsonPrimitive()) assertEquals(e.getValue(), b.get(e.getKey()), e.getKey());
            assertTrue(b.get("zzFake").getAsDouble() >= 1 && b.get("zzFake").getAsDouble() < 2);
        }
    }

    /** ⑥ 测试开关：档位不加小数，mistake.scale = 0 */
    @Test
    void testModeKeepsIntegerTiersAndNoMistakes() {
        ContentRegistry reg = ContentRegistry.get();
        HabitDraw.Result base = mace(reg, 3);
        assertEquals(1, base.profile().num("mistake.scale", -1), 0, "styles.json _base mistake.scale");
        HabitDraw.Result t = TierFrac.apply(base, 3, TierFrac.maxTier(reg), true);
        assertEquals(base.profile().habitTree().get("tier"), t.profile().habitTree().get("tier"));
        assertEquals(0, t.profile().num("mistake.scale", -1), 0);
        t.profile().override("mistake.scale", 100);
        assertEquals(100, t.profile().num("mistake.scale", -1), 0, "tests can still turn mistakes on");
    }
}
