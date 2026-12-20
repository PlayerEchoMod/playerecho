package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.core.Selector.Candidate;
import io.github.noncontextual.playerecho.brain.core.Selector.Params;
import io.github.noncontextual.playerecho.brain.core.Selector.Renorm;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 选招三步（param_layers §4.1、§4.3、§4.4；作者 10-30，k = 0 作者 10-31 Q8）：AC-PARAM-6 ①②③⑤⑦⑧、AC-PARAM-7 ①②。
 * 判据按 AC §22.0：z = 4.89 个标准误（单样本频率 SE = √(p₀(1 − p₀) / n)）；"恰好 0 / 1"的逐项断言不计入 m
 */
class SelectorTierTest {
    static final int N = 20_000;
    static final double Z = 4.89;
    static final Params K0 = new Params(0, 0, 10, Renorm.FLAT), K02 = new Params(0, 0, 10, Renorm.FLAT, 0.2);

    private static Map<String, Integer> draw(List<Candidate> cands, Params p, long seed) {
        Selector sel = new Selector();
        Rng rng = Rng.seeded(seed);
        Map<String, Integer> c = new HashMap<>();
        for (int i = 0; i < N; i++) {
            Candidate k = sel.select(i, cands, p, null, rng);
            c.merge(k == null ? "-" : k.key(), 1, Integer::sum);
        }
        return c;
    }

    private static void freq(Map<String, Integer> c, String key, double p0) {
        double f = c.getOrDefault(key, 0) / (double) N, se = Math.sqrt(p0 * (1 - p0) / N);
        System.out.printf(java.util.Locale.ROOT, "AC-PARAM-6 %s: %.4f vs %.4f, n %d, z %.2f%n", key, f, p0, N, (f - p0) / se);
        assertEquals(p0, f, Z * se, key);
    }

    /** 档 3：a 0.5 / b 0.3、c 不可用（权重 1）；档 2：d 1.0；档 1：e 2.0 */
    private static List<Candidate> table() {
        return List.of(Candidate.of("a", true, 1, 0.5, 3), Candidate.of("b", true, 0.2, 0.3, 3), Candidate.of("c", false, 1, 1, 3),
                Candidate.of("d", true, 1, 1.0, 2), Candidate.of("e", true, 1, 2.0, 1));
    }

    @Test
    void k0OnlyTopTierByWeight() {
        Map<String, Integer> c = draw(table(), K0, 1);
        assertEquals(0, c.getOrDefault("c", 0), "① 不可用项频率 = 0");
        assertEquals(0, c.getOrDefault("d", 0) + c.getOrDefault("e", 0), "② k = 0 次一档恰好 0");
        freq(c, "a", 0.5 / 0.8);
        freq(c, "b", 0.3 / 0.8);
    }

    @Test
    void k02NextTierWeighted() {
        Map<String, Integer> c = draw(table(), K02, 2);
        double sum = 0.5 + 0.3 + 0.2 * 1.0;
        freq(c, "a", 0.5 / sum);
        freq(c, "b", 0.3 / sum);
        freq(c, "d", 0.2 / sum);
        assertEquals(0, c.getOrDefault("e", 0), "⑤ 低 2 档频率 = 0");
    }

    @Test
    void topTierGoneNextTierTakesOver() {
        List<Candidate> t = List.of(Candidate.of("a", false, 1, 0.5, 3), Candidate.of("b", true, 0, 0.3, 3),
                Candidate.of("d", true, 1, 1.0, 2), Candidate.of("d2", true, 1, 3.0, 2), Candidate.of("e", true, 1, 2.0, 1));
        Map<String, Integer> c = draw(t, K0, 3);
        freq(c, "d", 0.25);
        freq(c, "d2", 0.75);
        assertEquals(0, c.getOrDefault("e", 0) + c.getOrDefault("a", 0) + c.getOrDefault("b", 0), "⑦ 档 3 不可用 / 适合度 0 时次一档成为最高档");
    }

    @Test
    void zeroWeightRemovedInStep1() {
        Map<String, Integer> c = draw(List.of(Candidate.of("t3", true, 1, 0, 3), Candidate.of("t2", true, 1, 0.4, 2)), K0, 4);
        assertEquals(N, c.getOrDefault("t2", 0), "⑧ 档 3 权重 0 不挡住档 2");
        int[] tier = {3, 2};
        assertEquals(1, TierPick.pick(new double[]{0, 0.4}, new boolean[]{true, true}, tier, 0, Rng.seeded(1)));
    }

    @Test
    void emptySetReturnsNoneThenReselects() {
        Selector sel = new Selector();
        Rng rng = Rng.seeded(5);
        for (int i = 0; i < 1000; i++) {
            assertNull(sel.select(i, List.of(Candidate.of("a", false, 1, 1, 3), Candidate.of("b", true, 1, 0, 2)), K0, null, rng), "AC-PARAM-7① 空集");
            assertEquals(-1, TierPick.pick(new double[]{1, 0}, new boolean[]{false, true}, new int[]{3, 2}, 0, rng));
            assertEquals(-1, WeightedChoice.pick(new double[]{1, 0}, new boolean[]{false, true}, rng));
        }
        assertEquals("a", sel.select(1000, List.of(Candidate.of("a", true, 1, 1, 3), Candidate.of("b", true, 1, 0, 2)), K0, null, rng).key(), "变可用后下一个决策点选中");
    }

    @Test
    void defensiveUniformWithinTopTier() {
        // AC-PARAM-7②：绕过第 1 步直接给最高档全 0 权重：最高档内均匀、低档 0
        double[] p = TierPick.within(new double[]{0, 0, 0, 0}, new boolean[]{true, true, true, true}, new int[]{3, 3, 3, 2}, 0);
        assertArrayEquals(new double[]{1 / 3.0, 1 / 3.0, 1 / 3.0, 0}, p, 1e-15);
        p = TierPick.within(new double[]{0, 0, 0}, new boolean[]{true, true, true}, new int[]{3, 3, 2}, 0.2);
        assertEquals(0.5, p[0], 1e-15);
        assertEquals(0, p[2], 0);
    }

    @Test
    void sameTierMatchesPlainWeightedChoiceBitForBit() {
        // 同档时 TierPick 与改前 WeightedChoice 抽法逐次相同（决策 trace 对照的前提）
        double[] w = {0.6, 0.4, 0.05, 0.1};
        boolean[] ok = {true, false, true, true};
        int[] t = {2, 2, 2, 2};
        Rng a = Rng.seeded(9), b = Rng.seeded(9);
        for (int i = 0; i < N; i++) assertEquals(WeightedChoice.pick(w, ok, a), TierPick.pick(w, ok, t, 0, b));
    }

    /** MACE §4.4.9：分组选招在各组内同档时与 pick 逐次相同；组内低档去掉、组的权重和整组保留 */
    @Test
    void groupedSameTierMatchesPickAndKeepsGroupMass() {
        double[] w = {0.3, 0.1, 0.6};
        boolean[] ok = {true, true, true};
        int[] same = {3, 3, 1}, grp = {0, 0, 1};
        Rng a = Rng.seeded(21), b = Rng.seeded(21);
        int[] flat = {3, 3, 3};
        for (int i = 0; i < N; i++) assertEquals(TierPick.pick(w, ok, flat, 0, a), TierPick.pickGrouped(w, ok, same, grp, 0, b));
        double[] p = TierPick.grouped(w, ok, new int[]{3, 2, 1}, grp, 0);
        double sum = java.util.Arrays.stream(p).sum();
        for (int i = 0; i < p.length; i++) p[i] /= sum;
        assertEquals(0.4, p[0], 1e-12);
        assertEquals(0.0, p[1], 0.0);
        assertEquals(0.6, p[2], 1e-12);
    }
}
