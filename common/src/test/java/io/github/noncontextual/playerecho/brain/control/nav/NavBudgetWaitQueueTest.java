package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** N1（SUITE1207b）：旧分配下额度用光拿 0 的兵，下一 tick 按等待时长先拿，不论它在本 tick 第几个来要 */
class NavBudgetWaitQueueTest {
    private final boolean capBefore = NavBudget.capOn;
    private static final NavParams P = params();

    private static NavParams params() {
        var p = PathSearchTest.P;
        return new NavParams(2000, 200, p.searchNodes(), p.marginXZ(), p.marginY(), p.heuristicWeight(), p.maxFall(), p.maxFallWater(),
                p.riskFall(), p.maxBreakTicks(), p.breakPenalty(), p.placePenalty(), p.doorTicks(), p.directMax(), p.directEvery(),
                p.repathEvery(), p.goalMoved(), p.deviation(), p.stuckTicks(), p.progressMin(), p.giveUpTicks(), p.reservedWait(), 0);
    }

    private static UUID id(int n) { return new UUID(0, n); }

    @BeforeEach void setUp() {
        NavBudget.capOn = false;
        NavBudget.reset();
    }

    @AfterEach void restore() {
        NavBudget.capOn = capBefore;
        NavBudget.reset();
        NavBudget.takeExpanded();
    }

    /** 12 个兵每 tick 同一先后要额度、给多少花多少（每份 200，一 tick 只够 10 名）；返回第 3 tick 各自拿到的 */
    private int[] threeTicks() {
        int[] got = new int[12];
        for (long t = 1; t <= 3; t++) {
            NavBudget.begin(t, P);
            for (int i = 0; i < 12; i++) {
                int g = NavBudget.grant(id(i), P);
                NavBudget.spend(id(i), g);
                if (t == 3) got[i] = g;
            }
        }
        return got;
    }

    @Test void ownersStarvedLastTickAreServedFirst() {
        int[] got = threeTicks();
        assertTrue(got[11] > 0, "the owner that has waited longest is funded although it asks last: " + java.util.Arrays.toString(got));
        int sum = 0;
        for (int g : got) sum += g;
        assertTrue(sum <= 2000, "total per tick unchanged: " + sum);
    }

    @Test void remainingExcludesReservations() {
        threeTicks();
        NavBudget.begin(4, P);
        assertTrue(NavBudget.remaining() < 2000, "one-off searches cannot take the waiting owners' reservation: " + NavBudget.remaining());
    }
}
