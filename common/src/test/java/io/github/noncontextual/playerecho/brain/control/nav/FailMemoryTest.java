package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** first_principles_1104 S3-1 B0：失败边表、同一（位置, 目标）失败计数、到期 */
class FailMemoryTest {
    static final long A = Moves.pack(0, 0, 0), B = Moves.pack(1, 0, 0), C = Moves.pack(0, 0, 1);

    @Test
    void failedEdgeIsKeyedByFromToAndKindAndExpires() {
        FailMemory m = new FailMemory();
        assertFalse(m.any(0));
        m.failEdge(A, B, Moves.Kind.BRIDGE, 100);
        assertTrue(m.any(0));
        assertTrue(m.failed(A, B, Moves.Kind.BRIDGE, 99));
        assertFalse(m.failed(A, B, Moves.Kind.WALK, 50), "other kind on the same cells is still allowed");
        assertFalse(m.failed(B, A, Moves.Kind.BRIDGE, 50), "reverse direction is a different edge");
        assertFalse(m.failed(A, C, Moves.Kind.BRIDGE, 50));
        assertFalse(m.failed(A, B, Moves.Kind.BRIDGE, 100), "expires at the until tick");
        assertFalse(m.any(100));
    }

    @Test
    void refailingKeepsTheLaterExpiry() {
        FailMemory m = new FailMemory();
        m.failEdge(A, B, Moves.Kind.BREAK, 200);
        m.failEdge(A, B, Moves.Kind.BREAK, 150);
        assertTrue(m.failed(A, B, Moves.Kind.BREAK, 180));
        m.failEdge(A, B, Moves.Kind.BREAK, 300);
        assertTrue(m.failed(A, B, Moves.Kind.BREAK, 250));
    }

    @Test
    void anyDropsExpiredEdges() {
        FailMemory m = new FailMemory();
        m.failEdge(A, B, Moves.Kind.WALK, 10);
        m.failEdge(A, C, Moves.Kind.WALK, 30);
        assertTrue(m.any(20));
        assertFalse(m.failed(A, B, Moves.Kind.WALK, 20));
        assertTrue(m.failed(A, C, Moves.Kind.WALK, 20));
        assertFalse(m.any(30));
    }

    @Test
    void sameSpotSameGoalReachesLimitOnTheThirdFailure() {
        FailMemory m = new FailMemory();
        assertFalse(m.count(A, 10, 5, 0, 2.0, 3));
        assertFalse(m.count(A, 10, 5, 0, 2.0, 3));
        assertTrue(m.count(A, 10, 5, 0, 2.0, 3));
        assertEquals(0, m.count(), "reset after reporting");
        assertFalse(m.count(A, 10, 5, 0, 2.0, 3), "counting starts over");
    }

    @Test
    void flatAndDownwardGoalsCountTheSameAsUpward() {
        for (int gy : new int[]{8, 0, -6}) {
            FailMemory m = new FailMemory();
            m.count(A, 10, gy, 0, 2.0, 3);
            m.count(A, 10, gy, 0, 2.0, 3);
            assertTrue(m.count(A, 10, gy, 0, 2.0, 3), "goal y " + gy);
        }
    }

    @Test
    void movingOrNewGoalRestartsTheCount() {
        FailMemory m = new FailMemory();
        m.count(A, 10, 0, 0, 2.0, 3);
        m.count(A, 10, 0, 0, 2.0, 3);
        assertFalse(m.count(B, 10, 0, 0, 2.0, 3), "different spot");
        assertEquals(1, m.count());
        m.count(B, 11, 0, 1, 2.0, 3);
        assertEquals(2, m.count(), "goal moved within slack is the same goal");
        assertFalse(m.count(B, 20, 0, 0, 2.0, 3), "goal moved beyond slack");
        assertEquals(1, m.count());
        assertFalse(m.count(B, 20, 3, 0, 2.0, 3), "goal changed level");
        assertEquals(1, m.count());
    }
}
