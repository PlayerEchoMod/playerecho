package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AttentionQueueTest {
    @Test
    void oneEventIsNotDelayed() {
        AttentionQueue q = new AttentionQueue();
        q.refractory(4);
        assertEquals(0, AttentionQueue.extra(q, "shield:1", 105));
    }

    @Test
    void simultaneousEventsQueueByTheRefractoryPeriod() {
        AttentionQueue q = new AttentionQueue();
        q.refractory(4);
        assertEquals(103, q.admit("shield:1", 103));
        assertEquals(107, q.admit("blast", 104));
        assertEquals(111, q.admit("pearl", 100));
        // 已登记的不变
        assertEquals(107, q.admit("blast", 200));
    }

    @Test
    void aClearedEventNoLongerBlocks() {
        AttentionQueue q = new AttentionQueue();
        q.refractory(4);
        q.admit("shield:1", 120);
        AttentionQueue.clear(q, "shield:1");
        assertEquals(101, q.admit("blast", 101));
    }

    @Test
    void eventsFarApartAreIndependent() {
        AttentionQueue q = new AttentionQueue();
        q.refractory(4);
        q.admit("a", 100);
        AttentionQueue.clear(q, "a");
        assertEquals(0, AttentionQueue.extra(q, "b", 200));
        assertEquals(0, AttentionQueue.extra(null, "c", 5));
    }
}
