package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.core.Selector.Candidate;
import io.github.noncontextual.playerecho.brain.core.Selector.Params;
import io.github.noncontextual.playerecho.brain.core.Selector.Renorm;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SelectorTest {
    private static final int N = 100_000;
    private static final Params FLAT = new Params(0.25, 0.3, 10, Renorm.FLAT);
    private static final Params NESTED = new Params(0.25, 0.3, 10, Renorm.NESTED);

    private static Map<String, Double> freq(List<Candidate> cands, Params p, String committed, long seed) {
        Selector sel = new Selector();
        Rng rng = Rng.seeded(seed);
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < N; i++) {
            Candidate c = sel.select(0, cands, p, committed, rng);
            counts.merge(c == null ? "<none>" : c.key(), 1, Integer::sum);
        }
        Map<String, Double> f = new HashMap<>();
        counts.forEach((k, v) -> f.put(k, v / (double) N));
        return f;
    }

    private static double f(Map<String, Double> m, String k) {
        return m.getOrDefault(k, 0.0);
    }

    @Test
    void weightedDrawMatchesWeights() {
        var m = freq(List.of(Candidate.of("a", true, 1, 0.6), Candidate.of("b", true, 1, 0.3), Candidate.of("c", true, 1, 0.1)), FLAT, null, 1);
        assertEquals(0.6, f(m, "a"), 0.01);
        assertEquals(0.3, f(m, "b"), 0.01);
        assertEquals(0.1, f(m, "c"), 0.01);
    }

    @Test
    void rarelyUsedSkillKeepsItsShare() {
        // 作者举盾桶 axeBreak 0.036 / waitOut 0.964：会但不爱用，不能被抹成 0
        var m = freq(List.of(Candidate.of("axeBreak", true, 1, 0.036), Candidate.of("waitOut", true, 1, 0.964)), FLAT, null, 2);
        double sigma = Math.sqrt(0.036 * 0.964 / N);
        assertEquals(0.036, f(m, "axeBreak"), 3 * sigma);
    }

    @Test
    void gatedCandidateRemovedAndRestRenormalised() {
        var m = freq(List.of(Candidate.of("a", false, 1, 0.6), Candidate.of("b", true, 1, 0.3), Candidate.of("c", true, 1, 0.1)), FLAT, null, 3);
        assertEquals(0, f(m, "a"));
        assertEquals(0.75, f(m, "b"), 0.01);
        assertEquals(0.25, f(m, "c"), 0.01);
    }

    @Test
    void suitabilityOnlyGates() {
        // 0.8.3 第 6 步（param_layers §4.1，审计 #8）：适合度只当门（> 0 即可用），不再按 cutFrac × 最大适合度剔除，也不乘进概率
        var m = freq(List.of(Candidate.of("a", true, 1.0, 0.1), Candidate.of("b", true, 0.2, 0.8), Candidate.of("c", true, 0.3, 0.1)), FLAT, null, 4);
        assertEquals(0.8, f(m, "b"), 0.01);
        assertEquals(0.1, f(m, "a"), 0.01);
        assertEquals(0.1, f(m, "c"), 0.01);
    }

    @Test
    void cutIgnoresGatedCandidatesWhenTakingMax() {
        var m = freq(List.of(Candidate.of("gone", false, 1.0, 1), Candidate.of("low", true, 0.1, 1)), FLAT, null, 5);
        assertEquals(1.0, f(m, "low"));
    }

    @Test
    void zeroSuitabilityOrNothingLeftGivesNull() {
        Selector sel = new Selector();
        assertNull(sel.select(0, List.of(Candidate.of("a", true, 0, 1), Candidate.of("b", false, 1, 1)), FLAT, null, Rng.seeded(6)));
        assertNull(sel.lastTrace().chosen());
        assertNull(sel.select(0, List.of(), FLAT, null, Rng.seeded(6)));
    }

    @Test
    void allZeroWeightsGiveNull() {
        // I13 / AC-PARAM-7①：权重 0 在第 1 步去掉，全为 0 = 空集，返回 null（这一 tick 不出手，下个决策点重选）
        var m = freq(List.of(Candidate.of("a", true, 1, 0), Candidate.of("b", true, 1, 0)), FLAT, null, 7);
        assertEquals(1.0, f(m, "<none>"));
    }

    @Test
    void zeroWeightAmongPositiveNeverDrawn() {
        var m = freq(List.of(Candidate.of("a", true, 1, 0), Candidate.of("b", true, 1, 1)), FLAT, null, 8);
        assertEquals(0, f(m, "a"));
    }

    @Test
    void commitmentBoostsOnlyTheCommittedKey() {
        var cands = List.of(Candidate.of("lunge", true, 1, 0.5), Candidate.of("arc", true, 1, 0.5));
        var m = freq(cands, FLAT, "lunge", 9);
        assertEquals(1.3 / 2.3, f(m, "lunge"), 0.01);
        var none = freq(cands, FLAT, null, 9);
        assertEquals(0.5, f(none, "lunge"), 0.01);
    }

    @Test
    void comboUseMultipliesWeight() {
        var m = freq(List.of(new Candidate("stunSlam", null, true, 1, 0.5, 1.0), Candidate.of("maceSmash", true, 1, 0.5)), FLAT, null, 10);
        assertEquals(2.0 / 3, f(m, "stunSlam"), 0.01);
    }

    private static List<Candidate> escape(boolean pearl) {
        return List.of(
                new Candidate("pearlThrow:escape", "displace", pearl, 1, 0.4, 0),
                new Candidate("windJump:escape", "displace", true, 1, 0.3, 0),
                new Candidate("retreat:escape", null, true, 1, 0.3, 0));
    }

    @Test
    void nestedKeepsGroupShareWhenMemberMissing() {
        var nested = freq(escape(false), NESTED, null, 11);
        assertEquals(0.7, f(nested, "windJump:escape"), 0.01);
        assertEquals(0.3, f(nested, "retreat:escape"), 0.01);

        var flat = freq(escape(false), FLAT, null, 11);
        assertEquals(0.5, f(flat, "windJump:escape"), 0.01);
        assertEquals(0.5, f(flat, "retreat:escape"), 0.01);
    }

    @Test
    void nestedEqualsFlatWhenEverythingAvailable() {
        var m = freq(escape(true), NESTED, null, 12);
        assertEquals(0.4, f(m, "pearlThrow:escape"), 0.01);
        assertEquals(0.3, f(m, "windJump:escape"), 0.01);
        assertEquals(0.3, f(m, "retreat:escape"), 0.01);
    }

    @Test
    void nestedGroupFullyMissingFallsBackToRest() {
        var cands = List.of(
                new Candidate("pearlThrow:escape", "displace", false, 1, 0.4, 0),
                new Candidate("windJump:escape", "displace", false, 1, 0.3, 0),
                new Candidate("retreat:escape", null, true, 1, 0.3, 0),
                new Candidate("webPlace:webSelf", null, true, 1, 0.1, 0));
        var m = freq(cands, NESTED, null, 13);
        assertEquals(0.75, f(m, "retreat:escape"), 0.01);
        assertEquals(0.25, f(m, "webPlace:webSelf"), 0.01);
    }

    @Test
    void failCooldownBlocksRedrawUntilExpired() {
        Selector sel = new Selector();
        var cands = List.of(Candidate.of("crit", true, 1, 1), Candidate.of("plain", true, 1, 1e-9));
        sel.failed("crit", 100, 10);
        Rng rng = Rng.seeded(14);
        for (long t = 100; t < 110; t++) assertEquals("plain", sel.select(t, cands, FLAT, null, rng).key(), "tick " + t);
        assertFalse(sel.cooling("crit", 110));
        int crit = 0;
        for (int i = 0; i < 100; i++) if (sel.select(110, cands, FLAT, null, rng).key().equals("crit")) crit++;
        assertEquals(100, crit);
    }

    @Test
    void traceRecordsEveryCandidate() {
        Selector sel = new Selector();
        Candidate picked = sel.select(5, List.of(Candidate.of("a", true, 1, 0.6), Candidate.of("b", false, 1, 0.4)), FLAT, null, Rng.seeded(15));
        Selector.Trace tr = sel.lastTrace();
        assertEquals(5, tr.tick());
        assertEquals("a", picked.key());
        assertEquals("a", tr.chosen());
        assertEquals(2, tr.rows().size());
        assertFalse(tr.rows().get(1).gate());
        assertEquals(1.0, tr.rows().get(0).p(), 1e-12);
        assertEquals(0.0, tr.rows().get(1).p(), 1e-12);
    }

    @Test
    void sameSeedSameSequence() {
        var cands = List.of(Candidate.of("a", true, 1, 0.6), Candidate.of("b", true, 1, 0.4));
        Selector s1 = new Selector(), s2 = new Selector();
        Rng r1 = Rng.seeded(42), r2 = Rng.seeded(42);
        for (int i = 0; i < 1000; i++) assertEquals(s1.select(i, cands, FLAT, null, r1).key(), s2.select(i, cands, FLAT, null, r2).key());
    }
}
