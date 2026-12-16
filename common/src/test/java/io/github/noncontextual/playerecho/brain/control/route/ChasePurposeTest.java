package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** B3-2（o11_batch3_interfaces §B3-2）：用途只经 RouteParams.keepWeight 进 keep 项 */
class ChasePurposeTest {
    static final Vec3 FROM = new Vec3(0.5, 64, 0.5), GOAL = new Vec3(30.5, 64, 0.5);

    static RouteContext ctx(Situation purpose, double walkTicks, double hp) {
        RouteContext c = MeansTest.ctx(FROM, GOAL, MeansTest.full(), false);
        c.situation = purpose;
        c.walkTicks = walkTicks;
        c.hp = hp;
        return c;
    }

    static Affordances gap() {
        return MeansTest.aff(FROM, GOAL, MeansTest.ground(10, 8, -1));
    }

    static Candidate best(Situation purpose, double walkTicks, double hp) {
        RouteContext c = ctx(purpose, walkTicks, hp);
        Affordances a = gap();
        List<Candidate> cs = RouteScorer.candidates(a, c).stream().filter(x -> x.kind() == MeansKind.WALK || x.kind() == MeansKind.PEARL).toList();
        return RouteScorer.choose(cs, RouteScorer.Offsets.of(Tuning.get(), Map.of()), 3, null).chosen();
    }

    /** 同一几何下最好的珍珠候选的 T + R：只差用途 */
    static double pearlTR(Situation purpose) {
        RouteContext c = ctx(purpose, Double.NaN, 20);
        Pearl m = new Pearl();
        double best = Double.POSITIVE_INFINITY;
        for (Candidate cand : m.propose(gap(), c)) {
            Features f = m.estimate(cand, c);
            if (f.feasible()) best = Math.min(best, f.T() + f.R());
        }
        assertTrue(Double.isFinite(best), "a pearl over the gap");
        return best;
    }

    @Test
    void keepWeightOrdersDisengageChaseFollow() {
        assertEquals(0, RouteParams.keepWeight(Situation.DISENGAGE));
        assertTrue(RouteParams.keepWeight(Situation.DISENGAGE) < RouteParams.keepWeight(Situation.CHASE));
        assertTrue(RouteParams.keepWeight(Situation.CHASE) < RouteParams.keepWeight(Situation.FOLLOW));
        for (Situation s : Situation.values()) assertTrue(RouteParams.keepWeight(s) >= 0, s.name());
    }

    @Test
    void sameGeometryChaseThrowsWhereFollowWalks() {
        assertEquals(pearlTR(Situation.FOLLOW), pearlTR(Situation.CHASE), 1e-9, "T and R do not depend on the purpose");
        RouteContext f = ctx(Situation.FOLLOW, Double.NaN, 20), ch = ctx(Situation.CHASE, Double.NaN, 20);
        double keepFollow = Tuning.get().keep(f, 1), keepChase = Tuning.get().keep(ch, 1);
        assertTrue(keepChase < keepFollow);
        // 走路用时落在两个 keep 之间：同一几何下只因用途系数选得不同
        double walk = pearlTR(Situation.FOLLOW) + (keepFollow + keepChase) / 2;
        assertEquals(MeansKind.WALK, best(Situation.FOLLOW, walk, 20).kind());
        assertEquals(MeansKind.PEARL, best(Situation.CHASE, walk, 20).kind());
        assertEquals(MeansKind.PEARL, best(Situation.DISENGAGE, walk, 20).kind());
    }

    @Test
    void lowHealthRaisesTheKeepCostForTheSamePurpose() {
        RouteContext full = ctx(Situation.CHASE, Double.NaN, 20), low = ctx(Situation.CHASE, Double.NaN, 6);
        assertTrue(Tuning.get().keep(low, 1) > Tuning.get().keep(full, 1));
        assertEquals(0, Tuning.get().keep(ctx(Situation.DISENGAGE, Double.NaN, 6), 1), 1e-12, "disengage keeps nothing back");
    }
}
