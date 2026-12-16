package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkSlotsTest {
    private final Object[] inv = new Object[36];
    private final WorkSlots work = new WorkSlots();

    @Test void onlyFetchedItemsReturnIncludingAfterConsumption() {
        inv[3] = new Object();
        assertNull(work.next(i -> inv[i]));
        inv[17] = new Object();
        work.borrowed(17, 3, inv[17], inv[3]);
        assertEquals(new LoadoutPlan.Move(17, 3), work.next(i -> inv[i]));
        inv[3] = null;
        assertEquals(new LoadoutPlan.Move(17, 3), work.next(i -> inv[i]));
        work.returned(3);
        assertNull(work.next(i -> inv[i]));
    }

    @Test void aPrefetchedItemWaitsForItsFirstUse() {
        inv[3] = new Object();
        work.prefetched(17, 3, null, inv[3], 0);
        assertNull(work.next(i -> inv[i]));
        work.used(3);
        assertEquals(new LoadoutPlan.Move(17, 3), work.next(i -> inv[i]));
    }

    @Test void emptySlotFallsBackWithoutDisplacingAnUnrelatedStack() {
        inv[4] = new Object();
        work.borrowed(11, 4, null, inv[4]);
        assertEquals(11, work.source(4, i -> inv[i]));
        inv[11] = new Object();
        assertEquals(9, work.source(4, i -> inv[i]));
        java.util.Arrays.fill(inv, 9, 36, new Object());
        assertNull(work.next(i -> inv[i]));
        inv[19] = null;
        assertEquals(19, work.source(4, i -> inv[i]));
        inv[4] = new Object();
        assertEquals(19, work.source(4, i -> inv[i]));
        work.returned(4);
        assertNull(work.next(i -> inv[i]));
    }

    @Test void followTheOriginalIfMovedAndKeepItsRecordAcrossAnotherFetch() {
        inv[1] = new Object();
        inv[11] = new Object();
        work.borrowed(11, 1, inv[11], inv[1]);
        inv[20] = inv[11];
        inv[11] = new Object();
        inv[12] = inv[1];
        inv[1] = new Object();
        work.borrowed(12, 1, inv[12], inv[1]);
        assertEquals(20, work.source(1, i -> inv[i]));
    }

    @Test void chainAcrossAnEmptyBucketOrBottleEndsAtTheOriginalItem() {
        for (String rest : new String[]{"bucket", "bottle"}) {
            Object first = inv[10] = new Object();
            work.borrowed(10, 2, first, new Object());
            inv[2] = rest;
            assertEquals(10, work.source(2, i -> inv[i]));
            work.borrowed(11, 2, rest, new Object());
            assertEquals(10, work.source(2, i -> inv[i]));
            work.borrowed(10, 2, inv[2], first);
            assertEquals(0, work.mask());
        }
    }

    @Test void unusedPrefetchExpiresAtIdleOrAtConfiguredDeadline() {
        int wait = ItemCategories.get().prefetchWaitTicks();
        inv[3] = new Object();
        work.prefetched(17, 3, null, inv[3], 10);
        work.release(9 + wait, false);
        assertNull(work.next(i -> inv[i]));
        work.release(10 + wait, false);
        assertEquals(17, work.source(3, i -> inv[i]));
        work.prefetched(17, 3, null, inv[3], 10);
        work.release(11, true);
        assertEquals(17, work.source(3, i -> inv[i]));
    }

    @Test void blocksInFlexStayAndCancelAnyPreviousLoan() {
        work.borrowed(17, 3, null, new Object());
        work.swapped(InvTxn.Work.BORROW, 15, 3, null, new Object(), true, 10);
        assertEquals(0, work.mask());
    }
}
