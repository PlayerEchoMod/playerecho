package io.github.noncontextual.playerecho.brain;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/** P4-0（perf_p4.md §4）：计数器只在剖析开着时记，read 原样返回被读的值 */
class PerfCountersTest {
    @AfterEach
    void off() {
        Prof.profile = false;
        Prof.COUNTS.clear();
    }

    @Test
    void readReturnsValueAndCountsOnlyWhenProfiling() {
        Prof.profile = false;
        Prof.COUNTS.clear();
        assertTrue(Prof.read("k", true));
        assertFalse(Prof.read("k", false));
        assertTrue(Prof.COUNTS.isEmpty());

        Prof.profile = true;
        assertTrue(Prof.read("k", true));
        assertFalse(Prof.read("k", false));
        Prof.count("n", 5);
        Prof.count("n", 7);
        assertArrayEquals(new long[]{2, 2}, Prof.COUNTS.get("k"));
        assertArrayEquals(new long[]{12, 2}, Prof.COUNTS.get("n"));
    }
}
