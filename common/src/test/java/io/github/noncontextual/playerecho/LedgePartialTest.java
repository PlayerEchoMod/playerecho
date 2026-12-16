package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.PlanState;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-RING-B1（research/idle_ring_1107 §2.1）：台上的半截路 = 目标在下方超过 maxFall、没到终点、终点仍比目标高出 maxFall 以上。
 * 采纳它不作废"想下去"，困住计时接着算（只在下到更低处时从头算）
 */
class LedgePartialTest {
    @Test
    void aPartialPathThatStaysOnTheLedgeIsNotASafePath() {
        assertTrue(PlanState.ledgePartial(false, 90, 90, 73, 3), "y=90 -> 73, partial ends on the ledge (0.8.9 log)");
        assertTrue(PlanState.ledgePartial(false, 80, 90, 73, 3), "went down part of the way but is still 7 above the goal");
        assertFalse(PlanState.ledgePartial(false, 76, 90, 73, 3), "within a normal fall of the goal: the rest is walkable");
        assertFalse(PlanState.ledgePartial(true, 90, 90, 73, 3), "a complete path is a safe path");
        assertFalse(PlanState.ledgePartial(false, 64, 64, 62, 3), "goal not far below: an ordinary partial path");
        assertFalse(PlanState.ledgePartial(false, 64, 64, 80, 3), "goal above (climbing) is not a ledge");
    }

    @Test
    void adoptingALedgePathKeepsTheStuckClockUntilTheSoldierGetsLower() {
        PlanState plan = new PlanState();
        Vec3 edge = new Vec3(10, 90, 0);
        plan.holdStuck(100, edge, Integer.MIN_VALUE, null);
        assertEquals(100, plan.stuckSince, "first ledge path starts the clock");
        int since = plan.stuckSince;
        Vec3 from = plan.stuckPos;
        plan.stuckSince = Integer.MIN_VALUE; // adopt(RESOLVE) clears it
        plan.holdStuck(160, new Vec3(16, 90, 3), since, from);
        assertEquals(100, plan.stuckSince, "walking along the ledge is not progress down");
        plan.holdStuck(220, new Vec3(18, 88.5, 3), since, from);
        assertEquals(220, plan.stuckSince, "got lower by more than a block: the clock starts again");
    }

    @Test
    void noPathWaitAfterALedgePathKeepsCountingAtTheSameSpot() {
        PlanState plan = new PlanState();
        Vec3 edge = new Vec3(10, 90, 0);
        plan.holdStuck(100, edge, Integer.MIN_VALUE, null);
        plan.invalidate(PlanState.Reason.NO_PATH, 140, edge.add(0.5, 0, 0), new PathSearch.Goal(20, 73, 0, 0));
        assertEquals(100, plan.stuckSince, "waiting where the ledge path ended continues the same stuck period (NAVIGATION §3.4 6)");
    }
}
