package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.DiveLine;
import io.github.noncontextual.playerecho.brain.core.FlightPlan;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** W4-F */
class WallRiskTest {
    @Test
    void noWallKeepsTheDive() {
        assertEquals(WallRisk.Choice.CONTINUE, WallRisk.pick(30, 0, 1, 9, true));
    }

    @Test
    void aWallWithRocketsPullsUpOver() {
        assertEquals(WallRisk.Choice.OVER, WallRisk.pick(30, 5, 1, 9, true));
    }

    @Test
    void aWallWithoutRocketsComparesTheStraightDiveWithGroundMelee() {
        assertEquals(WallRisk.Choice.CONTINUE, WallRisk.pick(30, 5, 1, 9, false), "30 - 5 > 9");
        assertEquals(WallRisk.Choice.ABORT, WallRisk.pick(12, 5, 1, 9, false), "12 - 5 < 9");
        assertEquals(WallRisk.Choice.CONTINUE, WallRisk.pick(12, 5, 0.5, 9, false), "a soldier that minds the wall less keeps diving");
    }

    @Test
    void aScrapeNeverCancelsADiveWithoutHeightAdvantage() {
        assertEquals(WallRisk.Choice.CONTINUE, WallRisk.pick(0.9, 0.04, 1, 0.9, false));
        assertEquals(WallRisk.Choice.ABORT, WallRisk.pick(0.9, 3, 1, 0.9, false));
    }

    private static Snapshot underRoof() {
        var s = new Snapshot();
        s.self.gliding = s.descend.probed = true;
        s.self.pos = new Vec3(0, 103, 0);
        s.self.eye = new Vec3(0, 103.4, 0);
        s.self.vel = new Vec3(1.5, -.1, 0);
        s.mace.headroom = 4.6;
        s.lift.flightTurnTicks = angle -> 3;
        s.descend.walls = new double[DescendView.WALLS];
        java.util.Arrays.fill(s.descend.walls, Double.POSITIVE_INFINITY);
        var target = new Vec3(20, 103, 0);
        var floor = new double[21];
        java.util.Arrays.fill(floor, Double.POSITIVE_INFINITY);
        floor[0] = Double.NEGATIVE_INFINITY;
        var plan = new FlightPlan(List.of(s.self.pos, target), List.of(FlightPlan.Clearance.CENTRE), 0, 40, List.of(floor));
        s.mace.dive = new DiveLine(plan, target, -90, 1);
        return s;
    }

    @Test void aRoofAloneDoesNotChargeHorizontalImpactDamage() {
        var s = underRoof();
        assertEquals(12, s.mace.dive.wallHitCost(s.self.pos, s.self.vel, 3));
        assertEquals(0, WallRisk.cost(s));
        s.descend.walls[6] = 2;
        assertEquals(12, WallRisk.cost(s));
        s.descend.walls[6] = 8;
        assertEquals(0, WallRisk.cost(s));
        s.descend.aheadBlocked = true;
        assertEquals(12, WallRisk.cost(s));
    }

    @Test void theCurrentCourseCanHitBeforeTheTurnUnderTheSameRoof() {
        var s = underRoof();
        s.self.vel = new Vec3(0, -.1, 1.5);
        assertEquals(0, WallRisk.cost(s));
        s.descend.walls[0] = 2;
        assertEquals(12, WallRisk.cost(s));
    }

    @Test void anUnobservedWallOrRoofKeepsTheOriginalEstimate() {
        var s = underRoof();
        s.mace.headroom = MaceView.HEADROOM_OPEN;
        assertEquals(12, WallRisk.cost(s));
        s.mace.headroom = 4.6;
        s.mace.dive.plan().floors().getFirst()[0] = 64;
        assertEquals(12, WallRisk.cost(s));
        s.mace.dive.plan().floors().getFirst()[0] = Double.NEGATIVE_INFINITY;
        s.lift.flightTurnTicks = angle -> DescendView.WALL_SIGHT;
        assertEquals(12, WallRisk.cost(s));
        s.lift.flightTurnTicks = angle -> 3;
        s.descend.walls = null;
        assertEquals(12, WallRisk.cost(s));
    }

    @Test
    void costReadsTheDiveLine() {
        Snapshot s = new Snapshot();
        assertEquals(0, WallRisk.cost(s), "no line, no cost");
        var plan = new FlightPlan(List.of(new Vec3(0, 80, 0), new Vec3(30, 64, 0)), List.of(FlightPlan.Clearance.CENTRE), 0, 40);
        s.mace.dive = new DiveLine(plan, new Vec3(30, 64, 0), -90, 4);
        s.self.pos = new Vec3(0, 80, 0);
        s.self.vel = new Vec3(1.5, -0.5, 0);
        assertEquals(DiveLine.wallDamage(1.5), WallRisk.cost(s), 1e-9);
        s.mace.dive = new DiveLine(plan, new Vec3(30, 64, 0), -90, Double.POSITIVE_INFINITY);
        assertEquals(0, WallRisk.cost(s));
    }
}
