package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * W5R-S2（ac_follow_down_sky：兵站在离地 64 格的一层上，首领在那一层底下，兵反复把珍珠扔到首领头顶的同一层 dy = 0）：
 * 落点到目标的剩余代价计入高出目标的落差（Primitives.rest），同层不拉近高差的落点不再比落到底下的好
 */
class PearlDropTest {
    static final Vec3 FROM = new Vec3(0.5, 64, 0.5), GOAL = new Vec3(12.5, 0, 0.5);

    static RouteContext ctx() {
        RouteContext c = MeansTest.ctx(FROM, GOAL, MeansTest.full(), false);
        c.situation = Situation.FOLLOW;
        return c;
    }

    @Test
    void aSameLayerLandingAboveTheGoalCostsTheDropItLeavesUndone() {
        RouteContext c = ctx();
        Pearl m = new Pearl();
        Vec3 over = new Vec3(12.5, 64, 0.5), down = new Vec3(16.5, 0, 0.5);
        // 2D 口径（改前）：头顶同层水平离目标 0 格，比落到地面（4 格）还近
        assertTrue(Primitives.walkRest(over, GOAL, c) < Primitives.walkRest(down, GOAL, c));
        Features high = m.estimate(Candidate.of(MeansKind.PEARL, over, "land", 12), c);
        Features low = m.estimate(Candidate.of(MeansKind.PEARL, down, "land", 16), c);
        assertTrue(high.feasible() && low.feasible());
        double drop = (64 - Tuning.get().m("fallSafe")) * Tuning.get().m("hpTicks");
        assertEquals(Primitives.walkRest(over, GOAL, c) + drop, Primitives.rest(over, GOAL, c), 1e-9);
        assertTrue(high.T() > low.T(), "dy=0 landing " + high.T() + " must not beat the landing that closes the 64-block drop " + low.T());
        assertTrue(high.T() - Primitives.time(Primitives.Prim.AIM, 1, c) > drop, "the drop is still owed after a same-layer pearl");
    }

    @Test
    void windPearlCountsTheSameDrop() {
        RouteContext c = ctx();
        WindPearl m = new WindPearl();
        Features high = m.estimate(Candidate.of(MeansKind.WIND_PEARL, new Vec3(12.5, 64, 0.5), "land", 12), c);
        Features low = m.estimate(Candidate.of(MeansKind.WIND_PEARL, new Vec3(16.5, 0, 0.5), "land", 16), c);
        assertTrue(high.feasible() && low.feasible());
        assertTrue(high.T() > low.T(), "wind + pearl: " + high.T() + " vs " + low.T());
    }

    @Test
    void onTheSameLayerTheRemainingCostIsTheOldWalkEstimate() {
        RouteContext c = ctx();
        Vec3 a = new Vec3(3.5, 64, 0.5), b = new Vec3(9.5, 64, 4.5), up = new Vec3(9.5, 66, 4.5);
        assertEquals(Primitives.walkRest(a, b, c), Primitives.rest(a, b, c), 1e-12);
        assertEquals(Primitives.walkRest(a, up, c), Primitives.rest(a, up, c), 1e-12, "going up keeps the rise term only");
        assertEquals(Primitives.walkRest(up, a, c), Primitives.rest(up, a, c), 1e-12, "a drop within fallSafe is free");
    }
}
