package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class FluidSearchBudgetTest {
    @Test void firstSearchAndRetryAfterMissUseTheSameClock() {
        var budget = new FluidSearchBudget();
        UUID owner = new UUID(0, 1);
        budget.acquire(owner, 9000, FluidSearchBudget.NEVER);
        assertTrue(budget.acquire(owner, 9001, FluidSearchBudget.NEVER));
        for (int t = 9001; t < 9021; t++) assertFalse(budget.acquire(owner, t, 9001));
        budget.acquire(owner, 9021, 9001);
        assertTrue(budget.acquire(owner, 9022, 9001));
    }

    @Test void threeHundredPersistentRequestsAllReceiveABoundedTurn() {
        var budget = new FluidSearchBudget();
        long[] last = new long[300];
        java.util.Arrays.fill(last, FluidSearchBudget.NEVER);
        for (int tick = 5000; tick <= 5050; tick++) {
            int grants = 0;
            for (int i = 0; i < last.length; i++) {
                if (budget.acquire(new UUID(0, i), tick, last[i])) {
                    last[i] = tick;
                    grants++;
                }
            }
            assertTrue(grants <= 6);
        }
        for (long t : last) assertNotEquals(FluidSearchBudget.NEVER, t);
    }
}
