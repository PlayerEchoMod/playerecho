package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GateRideTest {
    static RouteContext ctx(Vec3 from, Vec3 goal, GateOffer... gates) {
        RouteContext c = new RouteContext();
        c.from = from;
        c.goal = goal;
        c.gates = List.of(gates);
        return c;
    }

    @Test
    void noGatesNoCandidate() {
        RouteContext c = ctx(Vec3.ZERO, new Vec3(500, 0, 0));
        assertFalse(new GateRide().available(c));
        assertTrue(new GateRide().propose(null, c).isEmpty());
    }

    @Test
    void farGoalGateBeatsWalkingNearGoalDoesNot() {
        GateOffer g = new GateOffer(7, new Vec3(6, 0, 0), new Vec3(490, 0, 0), 90, new long[]{1});
        RouteContext far = ctx(Vec3.ZERO, new Vec3(500, 0, 0), g);
        Candidate cand = new GateRide().propose(null, far).getFirst();
        assertSame(g, GateRide.offer(cand, far));
        double gate = new GateRide().estimate(cand, far).T();
        double walk = Primitives.walkRest(far.from, far.goal, far);
        assertTrue(gate < walk / 3, "gate " + gate + " vs walk " + walk);
        RouteContext near = ctx(Vec3.ZERO, new Vec3(20, 0, 0), g);
        Candidate n = new GateRide().propose(null, near).getFirst();
        assertTrue(new GateRide().estimate(n, near).T() > Primitives.walkRest(near.from, near.goal, near), "a near goal walks");

        // GROUNDROUTE1228
        far.from = g.entry();
        double level = new GateRide().estimate(cand, far).T();
        far.from = g.entry().add(new Vec3(0, -4, 0));
        assertTrue(new GateRide().estimate(cand, far).T() > level);
        far.from = g.entry().add(new Vec3(0, 4, 0));
        assertEquals(level + Primitives.fall(4), new GateRide().estimate(cand, far).T(), 1e-9);

        // GATEFOLLOW1228
        near.situation = Situation.FOLLOW;
        Vec3 entry = new Vec3(-4, 0, 0);
        near.gates = List.of(new GateOffer(8, entry, near.goal, 80, new long[]{2}));
        var a = Affordances.scan(near.from, near.goal, 0, (x, z, y) -> Affordances.Column.at(0, false, false), 3);
        var t = Tuning.get();
        java.util.function.Supplier<MeansKind> best = () -> RouteScorer.choose(RouteScorer.candidates(a, near),
                RouteScorer.Offsets.population(t), t.kPerFamily(), RouteScorer.verifier(near, a)).chosen().kind();
        near.walkTicks = 80;
        assertEquals(MeansKind.WALK, best.get());
        near.walkTicks = 120;
        assertEquals(MeansKind.GATE, best.get());
        near.gates = List.of(new GateOffer(8, entry, near.goal, 110, new long[]{2}));
        assertEquals(MeansKind.WALK, best.get());
    }

    @Test
    void gateIsInTheScorer() {
        assertEquals(MeansFamily.GATE, MeansKind.GATE.family);
        RouteContext c = ctx(Vec3.ZERO, new Vec3(500, 0, 0), new GateOffer(1, new Vec3(4, 0, 0), new Vec3(500, 0, 0), 80, new long[]{1}));
        assertTrue(RouteScorer.MEANS.stream().anyMatch(m -> m.kind() == MeansKind.GATE));
    }
}
