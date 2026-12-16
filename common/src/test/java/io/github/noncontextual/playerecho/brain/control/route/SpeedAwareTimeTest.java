package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** B3-2b（o11_batch3_interfaces §B3-2 二次落地）：地面用时按 RouteContext.speed；起飞格 Goals.takeoffNear；长时烟花的爬升余量 */
class SpeedAwareTimeTest {
    @Test
    void walkingTimeScalesWithMovementSpeed() {
        RouteContext c = new RouteContext();
        double base = Primitives.time(Primitives.Prim.SPRINT, 20, c);
        assertEquals(20 * Primitives.SPRINT, base, 1e-9);
        c.speed = 0.56;
        assertEquals(base / 0.56, Primitives.time(Primitives.Prim.SPRINT, 20, c), 1e-9);
        assertEquals(20 * Primitives.WALK / 0.56, Primitives.time(Primitives.Prim.WALK, 20, c), 1e-9);
        Vec3 a = new Vec3(0.5, 64, 0.5), b = new Vec3(30.5, 64, 0.5);
        assertEquals(Primitives.walk(a, b, null) / 0.56, Primitives.walk(a, b, c), 1e-9);
        // 手段原语不跟移动速度（珍珠瞄准、烟花飞行）
        RouteContext fast = new RouteContext();
        fast.speed = 2;
        assertEquals(Primitives.time(Primitives.Prim.AIM, 1, null), Primitives.time(Primitives.Prim.AIM, 1, fast), 1e-9);
        assertEquals(Primitives.elytra(30, 5, null), Primitives.elytra(30, 5, fast), 1e-9);
    }

    @Test
    void straightLineWalkEstimateFollowsSpeed() {
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(30.5, 64, 0.5);
        RouteContext c = MeansTest.ctx(from, goal, MeansTest.full(), false);
        c.situation = Situation.CHASE;
        double walk = new io.github.noncontextual.playerecho.brain.control.route.Walk().estimate(Candidate.of(MeansKind.WALK, goal, "line", 0), c).T();
        c.speed = 0.5;
        double slow = new io.github.noncontextual.playerecho.brain.control.route.Walk().estimate(Candidate.of(MeansKind.WALK, goal, "line", 0), c).T();
        assertEquals(walk * 2, slow, 1e-6);
    }

    @Test
    void takeoffIsTheNearestClearCell() {
        Vec3 from = new Vec3(10.3, 64, 10.5);
        // 柱子占 x ≥ 11：x 10、11 两列起飞不开
        Goals.Takeoff probe = (x, y, z) -> y == 64 && x <= 9 ? new Vec3(x + 0.5, y, z + 0.5) : null;
        Vec3 at = Goals.takeoffNear(from, probe);
        assertEquals(new Vec3(9.5, 64, 10.5), at);
        assertNull(Goals.takeoffNear(from, (x, y, z) -> null));
        assertEquals(new Vec3(10.5, 64, 10.5), Goals.takeoffNear(from, (x, y, z) -> y == 64 ? new Vec3(x + 0.5, y, z + 0.5) : null));
        // 比 TAKEOFF_REACH 远的不要
        assertNull(Goals.takeoffNear(from, (x, y, z) -> x <= 10 - Goals.TAKEOFF_REACH - 1 ? new Vec3(x + 0.5, y, z + 0.5) : null));
    }

    @Test
    void longerRocketsClimbHigher() {
        double one = Primitives.boostRise(0, Primitives.boostTicks(1)), three = Primitives.boostRise(0, Primitives.boostTicks(3));
        assertTrue(three > one * 1.5, one + " / " + three);
        assertEquals(0, Primitives.boostRise(0, 0), 1e-9);
        assertTrue(Primitives.boostRise(1, 0) > 0);
        for (List<Double> p : List.of(List.of(0.0, 10.0), List.of(1.0, 20.0)))
            assertTrue(Primitives.boostRise(p.get(0), p.get(1)) < Primitives.boostRise(p.get(0), p.get(1) + 5));
    }
}
