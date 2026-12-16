package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RouteScorerTest {
    static RouteScorer.Offsets off(Map<MeansFamily, Double> m) {
        EnumMap<MeansFamily, Double> e = new EnumMap<>(MeansFamily.class);
        e.putAll(m);
        return new RouteScorer.Offsets(e);
    }

    static final RouteScorer.Offsets ZERO = off(Map.of());

    static Candidate c(MeansKind k, double T, double R) {
        return Candidate.of(k, new Vec3(T, R, 0), "t", 0).with(new Features(T, R, 0, 0));
    }

    @Test
    void utilityIsMinusTimeRiskKeepPlusFamilyOffset() {
        Candidate x = Candidate.of(MeansKind.WIND_GLIDE, Vec3.ZERO, "t", 0).with(new Features(100, 10, 4, 2));
        assertEquals(-(100 + 10 + 4) + 93, RouteScorer.utility(x, off(Map.of(MeansFamily.ELYTRA, 93.0))), 1e-9);
        assertEquals(MeansFamily.ELYTRA, x.family(), "wind + elytra is in the elytra family");
    }

    @Test
    void infeasibleCandidatesAreNeverChosen() {
        List<Candidate> cs = List.of(c(MeansKind.WALK, 100, 0), Candidate.of(MeansKind.PEARL, Vec3.ZERO, "t", 0).with(Features.NONE));
        assertEquals(Candidate.Status.INFEASIBLE, cs.get(1).status());
        assertEquals(MeansKind.WALK, RouteScorer.choose(cs, ZERO, 3, null).chosen().kind());
        assertNull(RouteScorer.choose(List.of(cs.get(1)), ZERO, 3, null).chosen());
    }

    @Test
    void elytraFamilyOffsetFlipsAClosePair() {
        // stage C #1: walk 127 vs elytra 138 → the 93-tick family offset makes elytra win
        List<Candidate> cs = List.of(c(MeansKind.WALK, 127, 0), c(MeansKind.ELYTRA, 138, 0));
        assertEquals(MeansKind.WALK, RouteScorer.choose(cs, ZERO, 3, null).chosen().kind());
        assertEquals(MeansKind.ELYTRA, RouteScorer.choose(cs, off(Map.of(MeansFamily.ELYTRA, 93.0)), 3, null).chosen().kind());
    }

    @Test
    void nestedRankingKeepsKPerFamilyAndOrdersFamiliesByTheirBest() {
        List<Candidate> cs = List.of(c(MeansKind.PEARL, 50, 0), c(MeansKind.PEARL, 60, 0), c(MeansKind.WIND_PEARL, 55, 0),
                c(MeansKind.WALK, 52, 0), c(MeansKind.ELYTRA, 70, 0));
        List<Candidate> r = RouteScorer.ranked(cs, ZERO, 2);
        assertEquals(4, r.size(), "pearl family capped at 2");
        assertEquals(List.of(50.0, 55.0, 52.0, 70.0), r.stream().map(x -> x.features().T()).toList(), "pearl family first (best 50), then walk, then elytra");
    }

    @Test
    void verifierRunsOnlyUntilTheFirstFeasibleAndFallsThrough() {
        List<Candidate> cs = List.of(c(MeansKind.PEARL, 50, 0), c(MeansKind.WALK, 60, 0), c(MeansKind.ELYTRA, 70, 0));
        int[] calls = {0};
        RouteScorer.Choice ch = RouteScorer.choose(cs, ZERO, 3, x -> {
            calls[0]++;
            return x.kind() != MeansKind.PEARL ? RouteScorer.Verdict.ok(null) : RouteScorer.Verdict.no("test");
        });
        assertEquals(MeansKind.WALK, ch.chosen().kind());
        assertEquals(2, calls[0], "elytra never verified");
        assertEquals(Candidate.Status.INFEASIBLE, ch.checked().get(0).status());
        assertEquals(Candidate.Status.FEASIBLE, ch.checked().get(1).status());
    }

    /** I4 */
    @Test
    void revisedFeaturesReRankBeforeTheChoice() {
        List<Candidate> cs = List.of(c(MeansKind.PEARL, 50, 0), c(MeansKind.WALK, 60, 0), c(MeansKind.ELYTRA, 70, 0));
        int[] calls = {0};
        RouteScorer.Choice ch = RouteScorer.choose(cs, ZERO, 3, x -> {
            calls[0]++;
            return RouteScorer.Verdict.ok(x.kind() == MeansKind.PEARL ? new Features(80, 0, 0, 0) : null);
        });
        assertEquals(MeansKind.WALK, ch.chosen().kind(), "pearl's exact T (80) falls behind walk (60)");
        assertEquals(2, calls[0], "elytra never verified");
        assertEquals(80, ch.checked().get(0).features().T(), 1e-9);
        assertEquals(Candidate.Status.FEASIBLE, ch.checked().get(0).status());
        assertEquals(java.util.Arrays.asList(null, null), ch.reasons());
        RouteScorer.Choice same = RouteScorer.choose(cs, ZERO, 3, x -> RouteScorer.Verdict.ok(x.kind() == MeansKind.PEARL ? new Features(55, 0, 0, 0) : null));
        assertEquals(MeansKind.PEARL, same.chosen().kind(), "revised but still first: chosen after one more ranking");
        assertEquals(55, same.chosen().features().T(), 1e-9);
        assertEquals(1, same.checked().size());
    }

    /** I4 */
    @Test
    void refusalReasonsLineUpWithChecked() {
        List<Candidate> cs = List.of(c(MeansKind.PEARL, 50, 0), c(MeansKind.WALK, 60, 0));
        RouteScorer.Choice ch = RouteScorer.choose(cs, ZERO, 3, x -> x.kind() == MeansKind.PEARL ? RouteScorer.Verdict.no("no-bank") : RouteScorer.Verdict.ok(null));
        assertEquals(java.util.Arrays.asList("no-bank", null), ch.reasons());
        RouteScorer.Choice none = RouteScorer.choose(cs, ZERO, 3, x -> RouteScorer.Verdict.ok(Features.NONE));
        assertNull(none.chosen(), "an ok verdict with infeasible revised features is a refusal");
        assertEquals(2, none.checked().size());
    }

    @Test
    void perSoldierFamilyOffsetShiftsTheChoiceDeterministically() {
        List<Candidate> cs = List.of(c(MeansKind.WALK, 100, 0), c(MeansKind.EDIT_PATH, 110, 0));
        Tuning t = Tuning.get();
        assertEquals(MeansKind.WALK, RouteScorer.choose(cs, RouteScorer.Offsets.of(t, Map.of()), 3, null).chosen().kind());
        assertEquals(MeansKind.EDIT_PATH, RouteScorer.choose(cs, RouteScorer.Offsets.of(t, Map.of(MeansFamily.BUILD, 15.0)), 3, null).chosen().kind());
    }

    @Test
    void tuningLoadsRiskTableAndKeep() {
        Tuning t = Tuning.get();
        assertEquals(112, t.family().get(MeansFamily.ELYTRA), 1e-9, "11-21 按 M6 鞘翅 T 重拟（routeScore.json family.status）");
        assertTrue(t.pFail(MeansKind.PEARL, 0) > t.pFail(MeansKind.PEARL, 3));
        assertEquals((t.pFail(MeansKind.PEARL, 1) + t.pFail(MeansKind.PEARL, 2)) / 2, t.pFail(MeansKind.PEARL, 1.5), 1e-12);
        assertEquals(0, t.pFail(MeansKind.WALK, 0), "walk has no table row");
        assertEquals(1, t.timeFactor(3), 1e-12);
        assertTrue(t.timeFactor(0) > 1);
        RouteContext c = new RouteContext();
        c.situation = Situation.DISENGAGE;
        double esc = t.keep(c, 1);
        c.situation = Situation.CHASE;
        double chase = t.keep(c, 1);
        c.situation = Situation.FOLLOW;
        double follow = t.keep(c, 1);
        assertTrue(esc < chase && chase < follow, "disengage > chase > follow (§9.6)");
        c.hp = 5;
        assertTrue(t.keep(c, 1) > follow, "costs more at low health");
    }

    @Test
    void handoverRechoosesOnlyWhenCombatReleases() {
        Handover h = new Handover();
        assertFalse(h.tick(false));
        assertFalse(h.tick(true));
        assertFalse(h.tick(true));
        assertTrue(h.tick(false));
        assertFalse(h.tick(false));
    }

    @Test
    void detourOrDigComparesTheTwoTickCostsOnly() {
        assertTrue(RouteScorer.detourOrDig(100, 99));
        assertFalse(RouteScorer.detourOrDig(100, 101));
        assertFalse(RouteScorer.detourOrDig(100, 100), "tie keeps the detour (no terrain edit)");
        assertFalse(RouteScorer.detourOrDig(100, Double.POSITIVE_INFINITY), "unbreakable line never digs");
        assertFalse(RouteScorer.detourOrDig(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY));
        assertTrue(RouteScorer.detourOrDig(Double.POSITIVE_INFINITY, 500));
    }
}
