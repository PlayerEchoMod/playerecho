package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** W3 I7：偏离事实只比计划上的走廊与有效期 */
class FlightPlanTest {
    static final FlightPlan PLAN = new FlightPlan(List.of(new Vec3(0, 64, 0), new Vec3(0, 76, 0), new Vec3(40, 70, 0), new Vec3(50, 64, 0)),
            List.of(FlightPlan.Clearance.CENTRE, new FlightPlan.Clearance(2, 5, Double.POSITIVE_INFINITY), new FlightPlan.Clearance(1, 0.5, Double.POSITIVE_INFINITY)), 100, 300);

    @Test
    void insideOffCorridorAndExpired() {
        assertEquals(FlightPlan.Fact.INSIDE, PLAN.fact(new Vec3(20, 73, 1.5), 150), "1.5 off a 2-wide segment");
        assertEquals(FlightPlan.Fact.OFF_CORRIDOR, PLAN.fact(new Vec3(20, 73, 2.5), 150), "2.5 off");
        assertEquals(FlightPlan.Fact.INSIDE, PLAN.fact(new Vec3(20, 90, 0), 150), "above the terrain is free");
        assertEquals(FlightPlan.Fact.OFF_CORRIDOR, PLAN.fact(new Vec3(20, 66, 0), 150), "7 below a 5-below segment");
        assertEquals(FlightPlan.Fact.EXPIRED, PLAN.fact(new Vec3(20, 73, 0), 301));
        // 竖直爬升段：只验过中线
        assertEquals(FlightPlan.Fact.INSIDE, PLAN.fact(new Vec3(0.2, 70, 0), 150));
        assertEquals(FlightPlan.Fact.OFF_CORRIDOR, PLAN.fact(new Vec3(0, 70, 0.5), 150));
        double[] d = PLAN.deviation(new Vec3(45, 67, 0.5));
        assertEquals(2, (int) d[0]);
        assertEquals(0.5, d[1], 1e-9);
        assertEquals(List.of(new Vec3(0, 76, 0), new Vec3(40, 70, 0), new Vec3(50, 64, 0)), PLAN.route());
        assertThrows(IllegalArgumentException.class, () -> new FlightPlan(List.of(Vec3.ZERO, Vec3.ZERO), List.of(), 0, 1));
    }

    /** W3 R3 L3：执行层按段问（换航点）、按地面剖面问提前滑向落点 */
    @Test
    void segmentContainmentAndFloorProfile() {
        assertTrue(PLAN.contains(1, new Vec3(1.5, 75, 0)), "next segment's corridor reaches back to its first waypoint");
        assertFalse(PLAN.contains(1, new Vec3(-3, 75, 0)), "6 short of the waypoint is not in the next corridor yet");
        assertFalse(PLAN.contains(3, new Vec3(45, 67, 0)));
        // 平地 64、离落点 10 格处一道 1 格高的坎（顶 66 = 方块 65 之上）：剖面按 1 格取样
        var pts = List.of(new Vec3(0, 70, 0), new Vec3(20, 70, 0), new Vec3(36, 64, 0));
        double[] cruise = new double[21], land = new double[17];
        java.util.Arrays.fill(cruise, 64);
        java.util.Arrays.fill(land, 64);
        land[6] = 66;
        var plan = new FlightPlan(pts, List.of(new FlightPlan.Clearance(3, 6, Double.POSITIVE_INFINITY), new FlightPlan.Clearance(3, 0, Double.POSITIVE_INFINITY)), 0, 200,
                List.of(cruise, land));
        assertEquals(66, plan.floorAt(1, new Vec3(26.4, 66, 0)), 1e-9);
        assertEquals(64, plan.floorAt(1, new Vec3(30, 66, 0)), 1e-9);
        assertTrue(plan.glideClear(new Vec3(10, 70, 0), new Vec3(36, 64, 0), 0), "straight glide stays above the kerb");
        assertFalse(plan.glideClear(new Vec3(10, 70, 0), new Vec3(36, 64, 0), 1.5), "not with a 1.5 margin");
        assertFalse(plan.glideClear(new Vec3(10, 70, 5), new Vec3(36, 64, 0), 0), "outside the 3-wide corridor");
        assertFalse(PLAN.glideClear(new Vec3(20, 73, 0), new Vec3(50, 64, 0), 0), "no profile, no guarantee");
    }

    @Test
    void diveLineCost() {
        var plan = new FlightPlan(List.of(new Vec3(0, 80, 0), new Vec3(30, 64, 0)), List.of(FlightPlan.Clearance.CENTRE), 0, 40);
        var line = new DiveLine(plan, new Vec3(30, 64, 0), -90, 20);
        assertEquals(10, line.ahead(new Vec3(10, 75, 0)), 1e-9);
        assertEquals(12, line.wallHitCost(new Vec3(10, 75, 0), new Vec3(1.5, -0.5, 0), 8), 1e-9, "10 ahead at 1.5 / tick: hit inside 8 ticks, 10 x 1.5 - 3");
        assertEquals(0, line.wallHitCost(new Vec3(10, 75, 0), new Vec3(1.0, -0.5, 0), 8), 1e-9, "10 ticks away: time to turn");
        assertEquals(0, new DiveLine(plan, new Vec3(30, 64, 0), -90, Double.POSITIVE_INFINITY).wallHitCost(Vec3.ZERO, new Vec3(2, 0, 0), 8));
    }
}
