package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AtomFailMemoryTest {
    /** FAILONE1212：旧表写的失败，按前提读的人也看得见；新表写的失败，不知道前提的人按记录自己的前提读，读完不删 */
    @Test
    void blockedReadsBothTables() {
        AtomFailMemory m = new AtomFailMemory();
        m.fail(AtomFailMemory.Kind.PLACE, 7, 100);
        assertTrue(m.blocked(AtomFailMemory.Kind.PLACE, 7, 42, 50, 0, AtomFailMemory.RETRY_COST));
        assertFalse(m.blocked(AtomFailMemory.Kind.PLACE, 7, 42, 100, 0, AtomFailMemory.RETRY_COST));
        m.record(AtomFailMemory.Kind.DIG, 9, 5, 0, 40);
        assertTrue(m.blocked(AtomFailMemory.Kind.DIG, 9, 10));
        assertEquals(1, m.strikes(AtomFailMemory.Kind.DIG, 9));
        assertFalse(m.blocked(AtomFailMemory.Kind.DIG, 9, 40));
    }

    /** FAILONE1212b：同一格有按前提记的新记录时只按它判，快淹死（代价低）立刻可再试，旧到期表不再顶着 */
    @Test
    void premisedReaderFollowsNewRecordOnly() {
        AtomFailMemory m = new AtomFailMemory();
        m.fail(AtomFailMemory.Kind.PLACE, 7, 200);
        m.record(AtomFailMemory.Kind.PLACE, 7, 42, 100, 4);
        assertTrue(m.blocked(AtomFailMemory.Kind.PLACE, 7, 42, 101, 4, AtomFailMemory.RETRY_COST));
        assertFalse(m.blocked(AtomFailMemory.Kind.PLACE, 7, 42, 101, 4, AtomFailMemory.cost(0)));
        assertFalse(m.blocked(AtomFailMemory.Kind.PLACE, 7, 43, 101, 4, AtomFailMemory.RETRY_COST));
    }

    @Test
    void failedUntilExpiryThenForgotten() {
        AtomFailMemory m = new AtomFailMemory();
        m.fail(AtomFailMemory.Kind.PLACE, 42L, 100);
        assertTrue(m.failed(AtomFailMemory.Kind.PLACE, 42L, 99));
        assertFalse(m.failed(AtomFailMemory.Kind.PLACE, 42L, 100));
        assertEquals(0, m.size(AtomFailMemory.Kind.PLACE, 100));
    }

    @Test
    void kindsAndKeysAreSeparate() {
        AtomFailMemory m = new AtomFailMemory();
        m.fail(AtomFailMemory.Kind.DIG, 7L, 50);
        assertFalse(m.failed(AtomFailMemory.Kind.PLACE, 7L, 0));
        assertFalse(m.failed(AtomFailMemory.Kind.DIG, 8L, 0));
        assertTrue(m.failed(AtomFailMemory.Kind.DIG, 7L, 0));
    }

    @Test
    void laterExpiryWins() {
        AtomFailMemory m = new AtomFailMemory();
        m.fail(AtomFailMemory.Kind.USE, 1L, 80);
        m.fail(AtomFailMemory.Kind.USE, 1L, 40);
        assertTrue(m.failed(AtomFailMemory.Kind.USE, 1L, 60));
    }

    // ---- 记录口径（backoff_audit_1207 §6.1） ----

    @Test
    void changedPremiseRetriesAtOnce() {
        AtomFailMemory m = new AtomFailMemory();
        m.record(AtomFailMemory.Kind.LEGS, 3L, 11L, 100);
        assertEquals(0, m.odds(AtomFailMemory.Kind.LEGS, 3L, 11L, 100, 20), 1e-9);
        assertEquals(1, m.odds(AtomFailMemory.Kind.LEGS, 3L, 12L, 100, 20), 1e-9, "premise changed: full odds");
        assertEquals(0, m.strikes(AtomFailMemory.Kind.LEGS, 3L), "the stale record is dropped");
    }

    @Test
    void samePremiseRecoversByHalfLifeAndNeverSeals() {
        AtomFailMemory m = new AtomFailMemory();
        m.record(AtomFailMemory.Kind.USE, 1L, 5L, 0);
        assertFalse(m.worth(AtomFailMemory.Kind.USE, 1L, 5L, 1, 20, AtomFailMemory.cost(1)), "not again at once");
        assertEquals(0.5, m.odds(AtomFailMemory.Kind.USE, 1L, 5L, 20, 20), 1e-9);
        assertTrue(m.worth(AtomFailMemory.Kind.USE, 1L, 5L, 20, 20, AtomFailMemory.cost(1)));
        // 同前提再失败：次数加一，半衰期跟着拉长；第 3 次也不封死
        m.record(AtomFailMemory.Kind.USE, 1L, 5L, 20);
        m.record(AtomFailMemory.Kind.USE, 1L, 5L, 20);
        assertEquals(3, m.strikes(AtomFailMemory.Kind.USE, 1L));
        assertEquals(0.5, m.odds(AtomFailMemory.Kind.USE, 1L, 5L, 80, 20), 1e-9);
        assertTrue(m.odds(AtomFailMemory.Kind.USE, 1L, 5L, 21, 20) > 0);
        // 前提不同的失败从 1 重数
        m.record(AtomFailMemory.Kind.USE, 1L, 6L, 90);
        assertEquals(1, m.strikes(AtomFailMemory.Kind.USE, 1L));
    }

    @Test
    void urgencyShortensTheWait() {
        assertEquals(20, AtomFailMemory.retryIn(1, 20, AtomFailMemory.cost(1)));
        assertEquals(40, AtomFailMemory.retryIn(2, 20, AtomFailMemory.cost(1)));
        assertEquals(4, AtomFailMemory.retryIn(1, 20, AtomFailMemory.cost(0.2)), "low hp: 20 × log2(1 / 0.9) = 3.04");
        assertEquals(0, AtomFailMemory.cost(0), 1e-9);
        AtomFailMemory m = new AtomFailMemory();
        m.record(AtomFailMemory.Kind.PLACE, 9L, 1L, 0);
        assertTrue(m.worth(AtomFailMemory.Kind.PLACE, 9L, 1L, 0, 4, AtomFailMemory.cost(0)), "dying: cost 0, any odds will do");
    }

    @Test
    void recordsAndLegacyAreSeparateAndClearTogether() {
        AtomFailMemory m = new AtomFailMemory();
        m.record(AtomFailMemory.Kind.DIG, 7L, 1L, 0);
        assertFalse(m.failed(AtomFailMemory.Kind.DIG, 7L, 0));
        m.clear();
        assertEquals(0, m.strikes(AtomFailMemory.Kind.DIG, 7L));
    }

    /** backoff_audit_1207 §6.9：邻域查询只看 where 选中的键，同前提按半衰期放开，前提变了立刻放开 */
    @Test
    void nearMatchesOnlySelectedKeysAndDecays() {
        AtomFailMemory m = new AtomFailMemory();
        m.record(AtomFailMemory.Kind.CLIMB, 10, 0, 100, 300);
        m.record(AtomFailMemory.Kind.CLIMB, 50, 0, 100, 300);
        assertTrue(m.near(AtomFailMemory.Kind.CLIMB, k -> k == 10, 0, 101, AtomFailMemory.RETRY_COST));
        assertFalse(m.near(AtomFailMemory.Kind.CLIMB, k -> k > 100, 0, 101, AtomFailMemory.RETRY_COST), "no key selected");
        assertFalse(m.near(AtomFailMemory.Kind.PLACE, k -> true, 0, 101, AtomFailMemory.RETRY_COST), "other kind");
        assertFalse(m.near(AtomFailMemory.Kind.CLIMB, k -> k == 10, 0, 400, AtomFailMemory.RETRY_COST), "one half-life later: worth again");
        assertFalse(m.near(AtomFailMemory.Kind.CLIMB, k -> k == 50, 7, 101, AtomFailMemory.RETRY_COST), "premise changed");
        assertEquals(0, m.strikes(AtomFailMemory.Kind.CLIMB, 50), "a changed premise drops the record");
    }
}
