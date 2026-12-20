package io.github.noncontextual.playerecho.brain.skill.mace;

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
        assertEquals(1, WallRisk.keep(30, 0, 1));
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

    @Test
    void theOpenerWeightShrinksSmoothlyWithTheWallCost() {
        double a = WallRisk.keep(30, 3, 1), b = WallRisk.keep(30, 12, 1);
        assertTrue(a < 1 && b < a && b > 0, a + " " + b);
        assertTrue(WallRisk.keep(30, 12, 2) < b, "higher aversion discounts more");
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
