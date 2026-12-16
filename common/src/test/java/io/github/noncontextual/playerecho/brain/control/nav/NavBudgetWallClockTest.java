package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** F1（docs/design/first_principles_1104.md「F1 + F2 实施细则」）：每 tick 寻路墙钟上限，假时钟驱动 */
class NavBudgetWallClockTest {
    /** 每次读时钟前进 400 µs：额度起点读 0，第 k 次每 16 节点检查读 k × 400 µs，上限 1 ms 时在第 3 次检查（48 节点）让出 */
    private static final long STEP = 400_000, CAP = 1_000_000;
    private static final PathSearch.Goal FAR = new PathSearch.Goal(150, 0, 0, 0);
    private final boolean capBefore = NavBudget.capOn;
    private final long[] t = {0};

    private static NavParams params(int nodes, int minGrant, long tickNanos) {
        var p = PathSearchTest.P;
        return new NavParams(nodes, minGrant, p.searchNodes(), p.marginXZ(), p.marginY(), p.heuristicWeight(), p.maxFall(), p.maxFallWater(),
                p.riskFall(), p.maxBreakTicks(), p.breakPenalty(), p.placePenalty(), p.doorTicks(), p.directMax(), p.directEvery(),
                p.repathEvery(), p.goalMoved(), p.deviation(), p.stuckTicks(), p.progressMin(), p.giveUpTicks(), p.reservedWait(), tickNanos);
    }

    private static UUID id(int n) { return new UUID(0, n); }

    private static PathSearch search(NavParams p) {
        return new PathSearch(new PathSearchTest.Grid(), p, 0, 0, 0, FAR, false, Moves.Style.NONE);
    }

    private void fakeClock() {
        NavBudget.capOn = true;
        NavBudget.reset();
        NavBudget.clock(() -> { long now = t[0]; t[0] += STEP; return now; });
    }

    @AfterEach void restore() {
        NavBudget.clock(null);
        NavBudget.capOn = capBefore;
        NavBudget.reset();
        NavBudget.takeExpanded();
        NavBudget.takeNanos();
    }

    @Test void searchYieldsBetweenNodesOnceTheTickWallTimeIsSpentAndLaterGrantsAreZero() {
        fakeClock();
        var p = params(2000, 200, CAP);
        NavBudget.begin(1, p);
        int grant = NavBudget.grant(id(0), p);
        assertEquals(2000, grant);
        var s = search(p);
        int n = s.step(grant);
        NavBudget.spend(id(0), n);
        assertEquals(PathSearch.Status.RUNNING, s.status(), "yield keeps the search running for the next tick");
        assertTrue(n > 0 && n < grant, "yielded before the node grant ran out: " + n);
        assertEquals(0, n % 16, "only checked every 16 nodes, between expansions");
        assertTrue(NavBudget.overTime());
        assertEquals(0, NavBudget.grant(id(1), p), "rest of this tick gets nothing");
        assertEquals(0, NavBudget.resume(id(1), p, 500), "a carried shared-route remainder is also stopped");
        NavBudget.spend(id(1), 0);
        NavBudget.begin(2, p);
        assertFalse(NavBudget.overTime());
        assertTrue(NavBudget.grant(id(1), p) > 0, "a new tick restores the allowance");
    }

    /** P3a 回归（SharedRoad partial / corridor）：墙钟上限不拒共享路校验——拒掉时兵改起私有 A*、从此不再借；额度与上限关着时相同 */
    @Test void sharedRouteValidationIsNotDeniedByTheWallClockCap() {
        fakeClock();
        var capped = params(2000, 200, CAP);
        NavBudget.begin(1, capped);
        int g0 = NavBudget.grant(id(0), capped);
        int n = search(capped).step(g0);
        NavBudget.spend(id(0), n);
        assertTrue(NavBudget.overTime());
        assertEquals(0, NavBudget.grant(id(1), capped), "private searches still stop");
        NavBudget.spend(id(1), 0);
        int shared = NavBudget.grantShared(id(2), capped);
        NavBudget.spend(id(2), 10);
        assertEquals(0, NavBudget.resume(id(2), capped, shared - 10), "the unused remainder handed to a private search stays capped");

        // 同一序列、上限关着（int3）：共享校验拿到的额度
        fakeClock();
        var off = params(2000, 200, 0);
        NavBudget.begin(1, off);
        NavBudget.grant(id(0), off);
        NavBudget.spend(id(0), n);
        NavBudget.grant(id(1), off);
        NavBudget.spend(id(1), 0);
        assertEquals(NavBudget.grant(id(2), off), shared, "same node grant as with the cap off");
        assertTrue(shared > 0);
    }

    @Test void zeroTickNanosDisablesTheCapAndStepUsesTheWholeGrant() {
        fakeClock();
        var p = params(2000, 200, 0);
        NavBudget.begin(1, p);
        int grant = NavBudget.grant(id(0), p);
        var s = search(p);
        int n = s.step(Math.min(grant, 120));
        NavBudget.spend(id(0), n);
        assertEquals(120, n);
        assertEquals(0, t[0], "the clock is not read at all when the cap is off");
        assertFalse(NavBudget.overTime());
    }

    @Test void stepOutsideAGrantNeverYields() {
        fakeClock();
        var p = params(2000, 200, CAP);
        NavBudget.begin(1, p);
        var s = search(p);
        assertEquals(120, s.step(120), "manual / test searches without a NavBudget grant are not time-limited");
    }
}
