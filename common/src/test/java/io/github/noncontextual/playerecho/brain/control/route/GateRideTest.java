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
    }

    @Test
    void gateIsInTheScorer() {
        assertEquals(MeansFamily.GATE, MeansKind.GATE.family);
        RouteContext c = ctx(Vec3.ZERO, new Vec3(500, 0, 0), new GateOffer(1, new Vec3(4, 0, 0), new Vec3(500, 0, 0), 80, new long[]{1}));
        assertTrue(RouteScorer.MEANS.stream().anyMatch(m -> m.kind() == MeansKind.GATE));
    }
}
