package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ThreatTableTest {
    private static final ThreatTable.Params P = new ThreatTable.Params(1, 1, 6, 1.1, 1.3, 4, 100, 40);

    @Test
    void oneLightPokeDoesNotPullOffTheCurrentTarget() {
        ThreatTable t = new ThreatTable(P);
        t.hit(2, 3, 0);
        assertEquals(-1, t.challenger(1, 50, 100, id -> 3, id -> true));
    }

    @Test
    void aHeavyAttackerInReachTakesOverAfterTheHold() {
        ThreatTable t = new ThreatTable(P);
        t.hit(2, 4, 0);
        t.hit(2, 4, 10);
        assertEquals(-1, t.challenger(1, 12, 20, id -> 3, id -> true), "hold not over");
        assertEquals(2, t.challenger(1, 12, 40, id -> 3, id -> true));
    }

    @Test
    void farAttackersNeedThirtyPercentMore() {
        ThreatTable t = new ThreatTable(P);
        t.hit(2, 6, 0);
        assertEquals(2, t.challenger(1, 0, 100, id -> 3, id -> true), "7 > 6*1.1");
        assertEquals(-1, t.challenger(1, 0, 100, id -> id == 1 ? 3 : 10, id -> true), "7 < 6*1.3");
    }

    @Test
    void aNearEnemyThatHasNotHitTakesOverAFarCurrentTarget() {
        ThreatTable t = new ThreatTable(P);
        assertEquals(5, t.challenger(1, 0, 100, id -> id == 1 ? 30 : 3, id -> true, 5), "6 > 6*4/30*1.1");
        assertEquals(-1, t.challenger(1, 0, 20, id -> id == 1 ? 30 : 3, id -> true, 5), "hold not over");
    }

    @Test
    void aNearEnemyThatHasNotHitDoesNotPullOffANearCurrentTarget() {
        ThreatTable t = new ThreatTable(P);
        assertEquals(-1, t.challenger(1, 0, 100, id -> 3, id -> true, 5));
        assertEquals(-1, t.challenger(1, 0, 100, id -> id == 1 ? 3 : 12, id -> true, 5), "far newcomer");
    }

    @Test
    void theCurrentTargetsOwnThreatRaisesTheBarAndThreatDecays() {
        ThreatTable t = new ThreatTable(P);
        t.hit(1, 9, 0);
        t.hit(2, 9, 0);
        assertEquals(-1, t.challenger(1, 0, 100, id -> 3, id -> true));
        assertEquals(10, t.value(2, 0), 1e-9);
        assertEquals(5, t.value(2, 100), 1e-9);
    }

    @Test
    void illegalCandidatesAreSkipped() {
        ThreatTable t = new ThreatTable(P);
        t.hit(2, 20, 0);
        t.hit(3, 10, 0);
        assertEquals(3, t.challenger(1, 0, 100, id -> 3, id -> id != 2));
    }
}
