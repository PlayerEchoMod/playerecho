package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** AC-MDEF-10 / AC-DRIFT-8：maceDef / drift 习惯抽取（GaitDraw 末尾追加 + DefenceDraw + ChoiceDraw 的 prefs maceDef 倍数） */
class MaceDefDrawTest {
    private static final int N = 2000;

    static HabitDraw.Result chain(ResolvedProfile prof, long seed) {
        ContentRegistry reg = ContentRegistry.get();
        return ChoiceDraw.draw(CrowdDraw.draw(DefenceDraw.apply(GaitDraw.draw(DescendDraw.draw(HabitDraw.draw(prof, Rng.seeded(seed), TierDistribution.skillSpec(reg), seed),
                Rng.seeded(seed ^ DescendDraw.SEED)), Rng.seeded(seed ^ GaitDraw.SEED))), Rng.seeded(seed ^ CrowdDraw.SEED)), seed);
    }

    /** 没有 maceDef / drift 节点、choiceJitter.items 里没有 maceDef.response 的同一档案（"加节点之前"） */
    static ResolvedProfile without(ResolvedProfile p, boolean dropMaceDef, boolean dropDrift) {
        JsonObject tree = p.habitTree();
        if (dropMaceDef) {
            tree.remove("maceDef");
            JsonObject cj = tree.getAsJsonObject("choiceJitter");
            JsonArray items = new JsonArray();
            for (JsonElement e : cj.getAsJsonArray("items")) if (!e.getAsString().equals("maceDef.response")) items.add(e);
            cj.add("items", items);
        }
        if (dropDrift) tree.remove("drift");
        return p.withHabits(tree);
    }

    /**
     * ①全部可行时人群份额与基础权重差 ≤ 0.04；②mainTotemUse：offhand = totem 全 0，其余 P(0) ∈ [0.27, 0.33]；④已有抽值逐项不变；⑤同种子同结果
     */
    @Test
    void ac_mdef_10_draw() {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile legacy = reg.unit("null", null);
        ResolvedProfile before = without(legacy, true, true);
        Map<String, Double> base = Map.of("sidestep", 0.50, "shield", 0.35, "cover", 0.15);
        Set<String> all = new LinkedHashSet<>(List.of("sidestep", "shield", "cover"));
        double[] share = new double[3];
        int totemUnits = 0, totemNonZero = 0, others = 0, othersZero = 0;
        for (long seed = 0; seed < N; seed++) {
            HabitDraw.Result r = chain(legacy, seed);
            assertEquals(r.drawn(), chain(legacy, seed).drawn(), "same seed same draws");
            HabitDraw.Result b = chain(before, seed);
            for (Map.Entry<String, Double> e : b.drawn().entrySet())
                if (!e.getKey().startsWith("bridgeLadder.") && !e.getKey().startsWith("compose.") && !e.getKey().startsWith("shield.rhythm.") && !e.getKey().startsWith("buildYield.") && !e.getKey().startsWith("portalFollow.") && !e.getKey().startsWith("free.") && !e.getKey().startsWith("realism.") && !e.getKey().startsWith("idle.shield") && !e.getKey().equals("tier.bridge"))
                    assertEquals(e.getValue(), r.drawn().get(e.getKey()), "seed " + seed + " " + e.getKey() + " changed by maceDef/drift nodes");
            for (Map.Entry<String, String> e : b.labels().entrySet())
                if (!e.getKey().startsWith("bridgeLadder.")) assertEquals(e.getValue(), r.labels().get(e.getKey()));
            ResolvedProfile p = r.profile();
            Map<String, Double> w = MaceDefence.response(p);
            double sum = 0;
            for (String c : all) sum += w.get(c);
            int i = 0;
            for (String c : all) share[i++] += w.get(c) / sum / N;
            double use = p.num("maceDef.mainTotemUse", -1);
            assertTrue(use >= 0 && use <= 1);
            if ("totem".equals(p.str("offhand.default", null))) {
                totemUnits++;
                if (use != 0) totemNonZero++;
            } else {
                others++;
                if (use == 0) othersZero++;
            }
            double t = p.num("tier.maceDefence", -1);
            assertTrue(t >= 1 && t <= 3, "tier.maceDefence " + t);
        }
        System.out.printf("AC-MDEF-10 share sidestep/shield/cover = %.3f/%.3f/%.3f totemUnits=%d nonZero=%d others P(0)=%.3f%n",
                share[0], share[1], share[2], totemUnits, totemNonZero, othersZero / (double) others);
        int i = 0;
        for (String c : all) assertEquals(base.get(c), share[i++], 0.04, c + " population share");
        assertTrue(totemUnits > 0);
        assertEquals(0, totemNonZero, "offhand=totem units with mainTotemUse > 0");
        double p0 = othersZero / (double) others;
        assertTrue(p0 >= 0.27 && p0 <= 0.33, "P(0) " + p0);
    }

    /** ③缺盾的兵 shield 份额 = 0，其余按乘过倍数的权重归一：20,000 次抽签频率差 ≤ 4 个标准误 */
    @Test
    void ac_mdef_10_missingShield() {
        ResolvedProfile p = chain(ContentRegistry.get().unit("null", null), 17).profile();
        Map<String, Double> w = MaceDefence.response(p);
        Set<String> feasible = new LinkedHashSet<>(List.of("sidestep", "cover"));
        double sum = w.get("sidestep") + w.get("cover");
        Rng rng = Rng.seeded(3);
        int n = 20_000, side = 0, shield = 0;
        for (int i = 0; i < n; i++) {
            String c = MaceDefence.pick(feasible, w, 0, p, rng);
            if ("sidestep".equals(c)) side++;
            if ("shield".equals(c)) shield++;
        }
        double ps = w.get("sidestep") / sum, f = side / (double) n;
        assertEquals(0, shield);
        assertTrue(Math.abs(f - ps) <= 4 * Math.sqrt(ps * (1 - ps) / n), "sidestep freq " + f + " vs " + ps);
    }

    /** 显式开启漂移：drift.draw.kOn 改回 bernoulli p（默认 12-07 关为 0，design/wemmbu_1207.md） */
    static ResolvedProfile driftOn(ResolvedProfile p, double kOn) {
        JsonObject tree = p.habitTree();
        JsonObject on = new JsonObject();
        on.addProperty("dist", "bernoulli");
        on.addProperty("p", kOn);
        tree.getAsJsonObject("drift").getAsJsonObject("draw").add("kOn", on);
        return p.withHabits(tree);
    }

    /** 12-07 默认关闭：每兵 drift.k = 0，其余抽值与开启时逐项相同 */
    @Test
    void ac_drift_off_by_default() {
        ResolvedProfile legacy = ContentRegistry.get().unit("null", null), on = driftOn(legacy, 0.75);
        for (long seed = 0; seed < N; seed++) {
            HabitDraw.Result r = chain(legacy, seed), o = chain(on, seed);
            assertEquals(0.0, r.profile().num("drift.k", -1), "seed " + seed);
            for (Map.Entry<String, Double> e : o.drawn().entrySet())
                if (!e.getKey().startsWith("drift.k")) assertEquals(e.getValue(), r.drawn().get(e.getKey()), "seed " + seed + " " + e.getKey());
        }
    }

    /** AC-DRIFT-8（显式开启 kOn p = 0.75）：drift.k P(0) ∈ [0.22, 0.28]、非零部分中位 ∈ [0.55, 0.65]、全部 ∈ [0, 1.5]；tau ∈ [100, 300]；加 drift 前后已有抽值（含 maceDef）不变；同种子同结果 */
    @Test
    void ac_drift_8_draw() {
        ResolvedProfile legacy = driftOn(ContentRegistry.get().unit("null", null), 0.75);
        ResolvedProfile before = without(legacy, false, true);
        int zero = 0;
        List<Double> nz = new ArrayList<>();
        for (long seed = 0; seed < N; seed++) {
            HabitDraw.Result r = chain(legacy, seed);
            HabitDraw.Result b = chain(before, seed);
            for (Map.Entry<String, Double> e : b.drawn().entrySet())
                if (!e.getKey().startsWith("bridgeLadder.") && !e.getKey().startsWith("compose.") && !e.getKey().startsWith("shield.rhythm.") && !e.getKey().startsWith("buildYield.") && !e.getKey().startsWith("portalFollow.") && !e.getKey().startsWith("free.") && !e.getKey().startsWith("realism.") && !e.getKey().startsWith("idle.shield") && !e.getKey().equals("tier.bridge"))
                    assertEquals(e.getValue(), r.drawn().get(e.getKey()), "seed " + seed + " " + e.getKey() + " changed by drift node");
            double k = r.profile().num("drift.k", -1), tau = r.profile().num("drift.tau", -1);
            assertTrue(k >= 0 && k <= 1.5, "k " + k);
            assertTrue(tau >= 100 && tau <= 300 && tau == Math.rint(tau), "tau " + tau);
            if (k == 0) zero++;
            else nz.add(k);
            double t = r.profile().num("tier.drift", -1);
            assertTrue(t >= 1 && t <= 3);
        }
        Collections.sort(nz);
        double p0 = zero / (double) N, med = nz.get(nz.size() / 2);
        System.out.printf("AC-DRIFT-8 P(k=0)=%.3f median(k|k>0)=%.3f%n", p0, med);
        assertTrue(p0 >= 0.22 && p0 <= 0.28, "P(0) " + p0);
        assertTrue(med >= 0.55 && med <= 0.65, "median " + med);
    }
}
