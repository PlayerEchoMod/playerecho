package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.NavGeometry;
import io.github.noncontextual.playerecho.move.PlanState;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import net.minecraft.world.phys.Vec3;

import static org.junit.jupiter.api.Assertions.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/** P4-0b（perf_p4.md §6）：PlanState 的作废 / 采用照一段脚本走，剖析开着与关着时规划字段逐项相同；开着时记下被丢的在跑搜索 */
class PlanStateProfileTest {
    private static final NavParams P = new NavParams(2000, 200, 4000, 16, 8, 1.5, 3, 16, 6, 60, 100, 60, 6, 32, 4,
            10, 2.0, 2.0, 20, 2.0, 40, 20);
    private static final PathSearch.Goal FAR = new PathSearch.Goal(150, 0, 0, 0), NEAR = new PathSearch.Goal(3, 0, 0, 0);

    /** y &lt; 0 实心，其余空气 */
    private static final BlockGrid FLAT = new BlockGrid() {
        @Override
        public int cell(int x, int y, int z) {
            return y < 0 ? Cell.SOLID : Cell.OPEN;
        }

        @Override
        public int breakTicks(int x, int y, int z) {
            return NO_BREAK;
        }

        @Override
        public boolean hasBlocks() {
            return false;
        }
    };

    @AfterEach
    void off() {
        Prof.profile = false;
        Prof.COUNTS.clear();
        NavProf.clear();
    }

    private static PathSearch running(int tick) {
        PathSearch s = new PathSearch(FLAT, P, 0, 0, 0, FAR, false, Moves.Style.NONE);
        s.step(5);
        NavProf.start(s, "first", tick);
        return s;
    }

    private static Path found() {
        PathSearch s = new PathSearch(FLAT, P, 0, 0, 0, NEAR, false, Moves.Style.NONE);
        s.step(10_000);
        return s.path();
    }

    private static List<Object> run(boolean profile) {
        Prof.profile = profile;
        PlanState plan = new PlanState();
        Path path = found();
        StringBuilder trace = new StringBuilder();
        plan.search = running(1);
        plan.invalidate(PlanState.Reason.EMERGENCY, 1);
        trace.append(plan.search != null);
        plan.invalidate(PlanState.Reason.DIRECT, 2);
        trace.append(plan.search != null);
        plan.search = running(3);
        plan.adopt(path, PlanState.Source.SIDE, NEAR, NEAR, 3);
        trace.append(plan.search != null);
        plan.search = running(4);
        plan.invalidate(PlanState.Reason.ROAD, 4);
        plan.search = running(5);
        plan.invalidate(PlanState.Reason.LEFT_WAIT, 5);
        plan.search = running(6);
        plan.invalidate(PlanState.Reason.WATCHDOG, 6, 2);
        plan.invalidate(PlanState.Reason.NO_PATH, 6, new Vec3(1, 2, 3), NEAR);
        trace.append(plan.search != null);
        plan.adopt(path, PlanState.Source.SHARED_IN_FLIGHT, NEAR, NEAR, 7);
        plan.search = running(8);
        plan.invalidate(PlanState.Reason.DISENGAGE);
        return Arrays.asList(trace.toString(), plan.search, plan.follow.path() == null ? null : plan.follow.path().steps(), plan.goal, plan.asked,
                plan.direct, plan.replan, plan.replanWhy, plan.lastSearch, plan.giveUpUntil, plan.noDirectUntil, plan.searchFall, plan.pathFall,
                plan.searchEmergency, plan.pathEmergency, plan.searchWide, plan.mixedFirst, plan.waitPos, plan.stuckSince, plan.stuckPos, plan.climbEditFor);
    }

    @Test
    void scriptedSequenceIsIdenticalWithProfilingOnAndOff() {
        List<Object> off = run(false);
        assertTrue(Prof.COUNTS.isEmpty());
        List<Object> on = run(true);
        assertEquals(off, on);
        for (String k : List.of("DIRECT", "side", "ROAD", "LEFT_WAIT", "sharedInFlight", "DISENGAGE"))
            assertArrayEquals(new long[]{1, 1}, Prof.COUNTS.get("nav:drop:" + k), k);
        assertNull(Prof.COUNTS.get("nav:drop:EMERGENCY"));
        assertNull(Prof.COUNTS.get("nav:drop:WATCHDOG"));
        assertArrayEquals(new long[]{6, 6}, Prof.COUNTS.get("nav:start:first"));
    }

    @Test
    void anAdjacentConstructionCellDropsTheOldPathWithoutRenewingItsClocks() {
        PlanState plan = new PlanState();
        Path oldPath = found();
        plan.adopt(oldPath, PlanState.Source.SIDE, NEAR, NEAR, 1);
        plan.lastSearch = 7; plan.stuckSince = 9; plan.giveUpUntil = 55; plan.noDirectUntil = 66;
        var next = new PathSearch.Goal(4, 0, 0, 0);
        assertTrue(plan.fixedGoal(next, 10), "a new precise cell cannot keep the previous adjacent construction path");
        assertNull(plan.follow.path());
        assertTrue(plan.replan);
        assertEquals(next, plan.asked);
        assertEquals(next, plan.goal);
        assertEquals(7, plan.lastSearch);
        assertEquals(9, plan.stuckSince);
        assertEquals(55, plan.giveUpUntil);
        assertEquals(66, plan.noDirectUntil);

        var pending = new PathSearch(FLAT, P, 0, 0, 0, next, false, Moves.Style.NONE);
        pending.step(2);
        plan.search = pending;
        int expanded = pending.expanded();
        // The original construction identity survives a temporary navigation projection.
        plan.asked = new PathSearch.Goal(3, -1, 0, 2);
        for (int i = 0; i < 300; i++) assertFalse(plan.fixedGoal(next, 11 + i));
        assertSame(pending, plan.search);
        assertEquals(expanded, pending.expanded(), "same-cell calls neither drop nor advance a pending search");
        plan.leaveConstruction();
        assertTrue(plan.fixedGoal(next, 400), "returning from ordinary navigation rechecks its old requested goal");
        assertNull(plan.search);
    }

    @Test
    void constructionCannotReconnectAnAdjacentCachedPathButKeepsSameCellAndOrdinaryReuse() {
        PlanState plan = new PlanState();
        Path cached = found();
        plan.adopt(cached, PlanState.Source.SIDE, NEAR, NEAR, 1);
        var next = new PathSearch.Goal(4, 0, 0, 0);
        assertFalse(NavGeometry.far(NEAR, next), "the old route is deliberately within ordinary goal hysteresis");
        assertTrue(plan.fixedGoal(next, 2));
        assertFalse(plan.reuseMatchesConstruction(NEAR, next), "an adjacent old route must not restore the discarded goal");
        assertTrue(plan.reuseMatchesConstruction(next, next), "the same construction cell may reconnect its own route");
        assertFalse(plan.reuseMatchesConstruction(next, NEAR), "a projected request cannot change the fixed construction identity");
        plan.leaveConstruction();
        assertTrue(plan.reuseMatchesConstruction(NEAR, next), "ordinary navigation retains its original hysteresis");
        assertEquals(NEAR.x(), cached.last().x(), "the reusable old route was not mutated");
    }

    @Test
    void theAskedGoalTakesPrecedenceAndAnEmptyPlanReleasesNoWork() {
        PlanState plan = new PlanState();
        var next = new PathSearch.Goal(4, 0, 0, 0);
        assertFalse(plan.fixedGoal(next, 1));
        assertEquals(next, plan.asked);
        plan.leaveConstruction();
        plan.adopt(found(), PlanState.Source.SIDE, NEAR, next, 2);
        var path = plan.follow.path();
        assertFalse(plan.fixedGoal(next, 3), "the original request already belongs to this construction cell");
        assertSame(path, plan.follow.path());
    }
}
