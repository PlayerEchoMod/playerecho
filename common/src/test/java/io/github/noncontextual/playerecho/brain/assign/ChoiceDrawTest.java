package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Selector;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AC-WEIGHT-4：候选权重 × 每兵倍数（prefs 表 LogNormal(1, 0.4)、物品选择表 LogNormal(1, 0.5)），独立随机流、已有抽签不变 */
class ChoiceDrawTest {
    private static final int N = 2000;

    private static HabitDraw.Result chain(ContentRegistry reg, String profile, long seed) {
        return CrowdDraw.draw(GaitDraw.draw(DescendDraw.draw(HabitDraw.draw(reg.unit("null", profile), Rng.seeded(seed), TierDistribution.skillSpec(reg), seed),
                Rng.seeded(seed ^ DescendDraw.SEED)), Rng.seeded(seed ^ GaitDraw.SEED)), Rng.seeded(seed ^ CrowdDraw.SEED));
    }

    private static double sd(List<Double> xs) {
        double m = xs.stream().mapToDouble(Double::doubleValue).average().orElse(0), v = 0;
        for (double x : xs) v += (x - m) * (x - m);
        return Math.sqrt(v / (xs.size() - 1));
    }

    private static double median(List<Double> xs) {
        List<Double> s = new ArrayList<>(xs);
        Collections.sort(s);
        return s.get(s.size() / 2);
    }

    /** ①人群有离散：每个候选 ln 倍数的标准差 ∈ [0.9σ, 1.1σ]、中位 ∈ [0.93, 1.07]；④其余抽值不变；⑤同种子同结果 */
    @Test
    void populationSpreadAndEarlierDrawsUnchanged() {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile legacy = reg.unit("null", null);
        double sp = legacy.num("choiceJitter.prefsSigma", 0), si = legacy.num("choiceJitter.itemSigma", 0);
        assertEquals(0.4, sp);
        assertEquals(0.5, si);
        Map<String, List<Double>> logs = new java.util.TreeMap<>();
        for (long seed = 0; seed < N; seed++) {
            HabitDraw.Result before = chain(reg, null, seed);
            HabitDraw.Result after = ChoiceDraw.draw(before, seed);
            assertEquals(after.drawn(), ChoiceDraw.draw(chain(reg, null, seed), seed).drawn(), "same seed same draws");
            for (Map.Entry<String, Double> e : before.drawn().entrySet()) assertEquals(e.getValue(), after.drawn().get(e.getKey()), "seed " + seed + " " + e.getKey());
            assertEquals(before.labels(), after.labels());
            for (Map.Entry<String, Double> e : after.drawn().entrySet()) {
                String k = e.getKey();
                if (k.startsWith("prefsUnit.")) logs.computeIfAbsent(k, x -> new ArrayList<>()).add(Math.log(e.getValue()));
            }
            ResolvedProfile p = after.profile(), b = before.profile();
            for (String item : new String[]{"airEscape.glide", "airEscape.pearl", "windLunge.via.wind", "windLunge.via.jump", "pearl.escapeTarget.away", "pearl.escapeTarget.cover", "pearl.escapeTarget.ally"})
                logs.computeIfAbsent("item." + item, x -> new ArrayList<>()).add(Math.log(p.num(item, -1) / b.num(item, -1)));
        }
        assertTrue(logs.keySet().stream().anyMatch(k -> k.startsWith("prefsUnit.engage.")), "engage candidates must be drawn");
        assertTrue(logs.containsKey("prefsUnit.engage.axeBreak"), "when-bucket candidates are drawn too");
        for (Map.Entry<String, List<Double>> e : logs.entrySet()) {
            double sigma = e.getKey().startsWith("item.") ? si : sp, s = sd(e.getValue());
            List<Double> m = new ArrayList<>();
            for (double l : e.getValue()) m.add(Math.exp(l));
            assertTrue(s >= 0.9 * sigma && s <= 1.1 * sigma, e.getKey() + " ln sd " + s);
            double med = median(m);
            assertTrue(med >= 0.93 && med <= 1.07, e.getKey() + " median " + med);
            assertEquals(N, e.getValue().size(), e.getKey());
        }
        System.out.printf("ChoiceDraw: %d multipliers per unit checked over %d units%n", logs.size(), N);
    }

    /** ②每段稳定：同一名兵多次查询、不同桶里同一候选的倍数相同；prefs() 返回的权重 = 基础 × 倍数 */
    @Test
    void perUnitStableAcrossQueriesAndBuckets() {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile base = reg.unit("null", null);
        ResolvedProfile p = ChoiceDraw.draw(chain(reg, null, 42), 42).profile();
        Map<String, Double> plain = base.prefs("engage", Map.of()), w1 = p.prefs("engage", Map.of()), w2 = p.prefs("engage", Map.of());
        assertEquals(w1, w2);
        for (Map.Entry<String, Double> e : plain.entrySet())
            assertEquals(e.getValue() * p.num("prefsUnit.engage." + e.getKey(), -1), w1.get(e.getKey()), 1e-12, e.getKey());
        double m = p.num("prefsUnit.engage.critTiming", -1);
        Map<String, Double> chase = p.prefs("engage", Map.of("chaseCrit", true));
        assertEquals(base.prefs("engage", Map.of("chaseCrit", true)).get("critTiming") * m, chase.get("critTiming"), 1e-12, "same multiplier in the when-bucket");
        assertNotEquals(1.0, m);
        p.overridePref("engage", "critTiming", 0.7);
        assertEquals(0.7, p.prefs("engage", Map.of()).get("critTiming"), 1e-12, "debug override is not multiplied");
    }

    /** ③缺一个候选：其余候选的抽签频率 = 乘过倍数的权重归一 ± 4 个标准误，缺的那个 = 0 */
    @Test
    void missingCandidateRenormalizesJitteredWeights() {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile p = ChoiceDraw.draw(chain(reg, null, 7), 7).profile();
        Map<String, Double> w = p.prefs("engage", Map.of());
        List<String> keys = new ArrayList<>(w.keySet());
        String missing = "critTiming";
        List<Selector.Candidate> cands = new ArrayList<>();
        double sum = 0;
        for (String k : keys) {
            boolean ready = !k.equals(missing);
            cands.add(Selector.Candidate.of(k, ready, 1, w.get(k)));
            if (ready) sum += w.get(k);
        }
        Selector sel = new Selector();
        Selector.Params prm = new Selector.Params(0, 0, 0, Selector.Renorm.FLAT);
        Map<String, Integer> count = new java.util.HashMap<>();
        int n = 20000;
        Rng rng = Rng.seeded(5);
        for (int i = 0; i < n; i++) count.merge(sel.select(i, cands, prm, null, rng).key(), 1, Integer::sum);
        assertEquals(0, count.getOrDefault(missing, 0).intValue());
        for (String k : keys) {
            if (k.equals(missing)) continue;
            double q = w.get(k) / sum, se = Math.sqrt(q * (1 - q) / n);
            assertEquals(q, count.getOrDefault(k, 0) / (double) n, 4 * se + 1e-9, k);
        }
    }

    /** 物品选择表写回后，WindLunge / AirEscape 读到的是乘过倍数的权重；mace 档案同样有倍数 */
    @Test
    void itemTablesWrittenBackForMaceToo() {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile mace = ChoiceDraw.draw(HabitDraw.draw(reg.unit("null", "commander"), Rng.seeded(3)), 3).profile();
        double wind = mace.num("windLunge.via.wind", -1), glide = mace.num("airEscape.glide", -1);
        assertTrue(wind > 0 && wind != 0.85, "windLunge.via.wind " + wind);
        assertTrue(glide > 0 && glide != 0.6, "airEscape.glide " + glide);
        assertTrue(mace.num("prefsUnit.engage.critTiming", -1) > 0);
    }
}
