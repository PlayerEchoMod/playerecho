package io.github.noncontextual.playerecho.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-SCALE-SAVE-1：每名兵一次的事件只标脏，按 tick 合并写（design/scale_700.md §3） */
class SaveCoalescerTest {
    @Test
    void sevenHundredEventsInOneTickWriteAtMostOnce() {
        int[] writes = {0};
        var c = new SaveCoalescer(() -> { writes[0]++; return true; });
        for (int i = 0; i < 700; i++) c.mark();
        assertEquals(0, writes[0], "marking never writes");
        c.tick(1000);
        assertEquals(1, writes[0]);
        for (int t = 1000; t < 1000 + SaveCoalescer.FLUSH_EVERY; t++) {
            for (int i = 0; i < 700; i++) c.mark();
            c.tick(t);
        }
        assertEquals(1, writes[0], "at most one write per window");
        c.tick(1000 + SaveCoalescer.FLUSH_EVERY);
        assertEquals(2, writes[0]);
    }

    @Test
    void cleanTicksNeverWrite() {
        int[] writes = {0};
        var c = new SaveCoalescer(() -> { writes[0]++; return true; });
        for (int t = 0; t < 200; t++) c.tick(t);
        assertEquals(0, writes[0]);
    }

    @Test
    void synchronousSaveClearsDirt() {
        int[] writes = {0};
        var c = new SaveCoalescer(() -> { writes[0]++; return true; });
        c.mark();
        c.saved();
        assertFalse(c.dirty());
        c.tick(5000);
        assertEquals(0, writes[0]);
    }

    @Test
    void failedWriteRetriesNextWindowAndStopFlushes() {
        boolean[] ok = {false};
        int[] writes = {0};
        var c = new SaveCoalescer(() -> { writes[0]++; return ok[0]; });
        c.mark();
        c.tick(0);
        assertTrue(c.dirty(), "failed write keeps the data dirty");
        c.tick(5);
        assertEquals(1, writes[0], "no retry inside the window");
        ok[0] = true;
        c.flush(6);
        assertEquals(2, writes[0], "server stop flushes immediately");
        assertFalse(c.dirty());
        c.flush(7);
        assertEquals(2, writes[0], "nothing dirty, nothing written");
    }
}
