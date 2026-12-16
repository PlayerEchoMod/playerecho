package io.github.noncontextual.playerecho.brain.control.route;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** M7 预约表（movement_fit_o11 §2.7）：容量、TTL、离场放掉、去重、等待估计 */
class ReservationsTest {
    private static final String W = "minecraft:overworld", OTHER = "minecraft:the_nether";

    private static UUID id(int n) { return new UUID(0, n); }

    private static Reservations.Resource land(int x, int z) {
        return Reservations.Resource.of(Reservations.Kind.LANDING, W, x, 64, z);
    }

    /** BF1129 #2a：搭路计划格每兵一份，换路覆盖、放掉只放自己的；release(owner) 与 clear 一起清 */
    @Test
    void bridgePlanIsOnePerOwnerAndReleasedWithTheOwner() {
        Reservations r = new Reservations();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertFalse(r.anyBridgePlan("w"));
        r.planBridge(a, "w", new long[]{Reservations.pack(1, 64, 0), Reservations.pack(2, 64, 0)});
        r.planBridge(b, "w", new long[]{Reservations.pack(2, 64, 0)});
        assertTrue(r.bridgePlannedByOther("w", 2, 64, 0, b), "the later publisher still sees the earlier plan");
        assertTrue(r.bridgePlannedByOther("w", 1, 64, 0, b));
        assertFalse(r.bridgePlannedByOther("w", 1, 64, 0, a), "own plan is not someone else's");
        assertFalse(r.bridgePlannedByOther("v", 1, 64, 0, b), "other world");
        r.planBridge(a, "w", new long[]{Reservations.pack(5, 64, 0)});
        assertFalse(r.bridgePlannedByOther("w", 1, 64, 0, b), "new path replaces the old cells");
        assertTrue(r.bridgePlannedByOther("w", 2, 64, 0, a), "a's replan does not drop b's overlapping cell");
        r.release(b);
        assertFalse(r.bridgePlannedByOther("w", 2, 64, 0, a));
        r.planBridge(a, "w", null);
        assertFalse(r.anyBridgePlan("w"));
        r.planBridge(a, "w", new long[]{Reservations.pack(5, 64, 0)});
        r.clear(Reservations.Kind.BRIDGE_PLAN);
        assertFalse(r.anyBridgePlan("w"));
    }

    @Test
    void replacingTheLatestBridgePlanLeavesAnOverlappingEarlierPublisher() {
        var r = new Reservations();
        UUID first = new UUID(0, 1), latest = new UUID(0, 2);
        long edge = Reservations.pack(7, 64, 0);
        r.planBridge(first, "w", new long[]{edge});
        r.planBridge(latest, "w", new long[]{edge});
        r.planBridge(latest, "w", new long[]{Reservations.pack(9, 64, 0)});
        assertTrue(r.bridgePlannedByOther("w", 7, 64, 0, latest));
        assertFalse(r.bridgePlannedByOther("w", 7, 64, 0, first));
    }

    @Test
    void oneHolderPerCellOthersQueue() {
        Reservations r = new Reservations();
        assertTrue(r.reserve(land(0, 0), id(1), 0, 40));
        assertFalse(r.reserve(land(0, 0), id(2), 1, 40));
        assertEquals(id(1), r.occupiedBy(W, 0, 64, 0, id(2), 1, Reservations.Kind.LANDING));
        assertNull(r.occupiedBy(W, 0, 64, 0, id(1), 1, Reservations.Kind.LANDING), "own hold is not occupied for self");
        assertNull(r.occupiedBy(OTHER, 0, 64, 0, id(2), 1, Reservations.Kind.LANDING), "worlds are separate");
        assertEquals(1, r.waiting(land(0, 0)));
    }

    @Test
    void holdExpiresAfterTtlWithoutRenewal() {
        Reservations r = new Reservations();
        r.reserve(land(0, 0), id(1), 0, 10);
        assertNotNull(r.holder(land(0, 0), 10));
        assertNull(r.holder(land(0, 0), 11));
        assertTrue(r.reserve(land(0, 0), id(2), 11, 10));
        r.reserve(land(1, 0), id(3), 0, 10);
        r.reserve(land(1, 0), id(3), 8, 10);
        assertNotNull(r.holder(land(1, 0), 18), "renewing keeps it alive");
    }

    @Test
    void onePerOwnerPerKindMovingReleasesTheOld() {
        Reservations r = new Reservations();
        r.reserve(land(0, 0), id(1), 0, 40);
        r.reserve(land(5, 5), id(1), 1, 40);
        assertNull(r.holder(land(0, 0), 2));
        assertEquals(id(1), r.holder(land(5, 5), 2).owner);
        Reservations.Resource stand = Reservations.Resource.of(Reservations.Kind.STAND, W, 0, 64, 0);
        assertTrue(r.reserve(stand, id(1), 2, 40), "a different kind is a separate hold");
        assertNotNull(r.holder(land(5, 5), 3));
    }

    @Test
    void releaseOnDeathFreesEveryKindIncludingClimbSlots() {
        Reservations r = new Reservations();
        r.reserve(land(0, 0), id(1), 0, 40);
        r.claim(Reservations.Resource.of(Reservations.Kind.BRIDGE_HEAD, W, 3, 63, 0), id(1), Reservations.pack(2, 64, 0), 0, 10);
        r.passage(W, id(1), 0, 5);
        assertTrue(r.climb().request(W, 0, 90, 0, id(1), 10, 70, 64, 1, 0));
        r.reserve(land(9, 9), id(2), 0, 40);
        r.reserve(land(9, 9), id(1), 0, 40);
        r.release(id(1));
        assertNull(r.holder(land(0, 0), 1));
        assertNull(r.occupiedBy(W, 3, 63, 0, id(2), 1, Reservations.Kind.BRIDGE_HEAD));
        assertEquals(Long.MAX_VALUE, r.passageOf(W, id(1), 1));
        assertFalse(r.climb().holds(id(1)));
        assertEquals(0, r.waiting(land(9, 9)), "the dead soldier also leaves the queues it stood in");
    }

    @Test
    void movedTablesReleaseOnDeathTooExceptAllyBlocks() {
        Reservations r = new Reservations();
        Reservations.Resource pillar = new Reservations.Resource(Reservations.Kind.PILLAR, W, (long) 5 << 32 | 7);
        r.claim(pillar, id(1), Reservations.NO_CELL, 0, 20);
        r.claim(Reservations.Resource.of(Reservations.Kind.DECK, W, 1, 64, 1), id(1), Reservations.NO_CELL, 0, 39);
        r.claim(Reservations.Resource.of(Reservations.Kind.BED, W, 2, 64, 2), id(1), Reservations.NO_CELL, 0, 199);
        r.claim(Reservations.Resource.of(Reservations.Kind.LIFT, W, 3, 70, 3), id(1), Reservations.NO_CELL, 0, 600);
        r.exits().claim(W, id(1), 11, 12, 13, true, 5, 0);
        r.allyBlocks().record(W, 99, id(1), "side", "stone", 1, 0);
        assertEquals(id(1), r.holder(pillar, 20).owner);
        assertNull(r.holder(pillar, 21), "PILLAR keeps PillarClaims' 20-tick lease");
        r.release(id(1));
        for (Reservations.Kind k : List.of(Reservations.Kind.DECK, Reservations.Kind.BED, Reservations.Kind.LIFT)) assertNull(r.holdOf(id(1), k, 1), k.name());
        assertEquals(0, r.exits().size(), "water exit claims leave with the soldier");
        assertEquals(1, r.allyBlocks().size(), "placed blocks are a world fact and stay (as before)");
        r.clearAll();
        assertEquals(0, r.allyBlocks().size());
    }

    @Test
    void freeDropsWhoeverHoldsTheCell() {
        Reservations r = new Reservations();
        Reservations.Resource d = Reservations.Resource.of(Reservations.Kind.DECK, W, 1, 64, 1);
        r.claim(d, id(2), Reservations.NO_CELL, 0, 39);
        r.free(d, 1);
        assertNull(r.holder(d, 1));
        assertNull(r.holdOf(id(2), Reservations.Kind.DECK, 1));
    }

    @Test
    void repeatedRequestsAreDeduped() {
        Reservations r = new Reservations();
        r.reserve(land(0, 0), id(1), 0, 40);
        for (int t = 1; t <= 5; t++) r.reserve(land(0, 0), id(2), t, 40);
        assertEquals(1, r.waiting(land(0, 0)), "one soldier asking every tick is one waiter");
        r.reserve(land(0, 0), id(1), 5, 40);
        assertEquals(0, r.holder(land(0, 0), 5).since, "renewal by the holder keeps its start");
    }

    @Test
    void expectedWaitCountsHolderRemainderAndQueue() {
        Reservations r = new Reservations();
        int s = Reservations.SERVICE.get(Reservations.Kind.LANDING);
        assertEquals(0, r.expectedWait(land(0, 0), 0));
        r.reserve(land(0, 0), id(1), 0, 40);
        assertEquals(s, r.expectedWait(land(0, 0), 0), 1e-9);
        assertEquals(s - 8, r.expectedWait(land(0, 0), 8), 1e-9);
        assertEquals(s / 4.0, r.expectedWait(land(0, 0), 30), 1e-9, "a holder past its service time still counts a little");
        r.reserve(land(0, 0), id(2), 8, 40);
        r.reserve(land(0, 0), id(3), 8, 40);
        assertEquals(s - 8 + 2 * s, r.expectedWait(land(0, 0), 8), 1e-9);
        assertEquals(s - 8 + s, r.expectedWait(land(0, 0), id(3), 8), 1e-9, "the asker in the queue counts only who is ahead");
        assertEquals(0, r.expectedWait(land(0, 0), id(1), 8), "the holder does not wait");
        assertEquals(s / 4.0 + 2 * s, r.expectedWait(land(0, 0), 41), 1e-9, "after the holder expires its queue still waits");
    }

    @Test
    void climbWaitFollowsSlotsAndDistanceOrder() {
        Reservations r = new Reservations();
        Reservations.Resource c = Reservations.Resource.of(Reservations.Kind.CLIMB, W, 0, 90, 0);
        int s = Reservations.SERVICE.get(Reservations.Kind.CLIMB);
        assertEquals(0, r.expectedWait(c, 0));
        assertTrue(r.climb().request(W, 0, 90, 0, id(1), 10, 70, 64, 2, 0));
        assertEquals(0, r.expectedWait(c, 0), "a free slot is no wait");
        assertTrue(r.climb().request(W, 0, 90, 0, id(2), 10, 70, 64, 2, 0));
        assertEquals(s, r.expectedWait(c, 0), 1e-9);
        assertFalse(r.climb().request(W, 0, 90, 0, id(3), 5, 70, 64, 2, 1));
        assertFalse(r.climb().request(W, 0, 90, 0, id(4), 30, 70, 64, 2, 1));
        assertEquals(s, r.expectedWait(c, id(3), 1), 1e-9, "nearest waiter is next");
        assertEquals(s, r.expectedWait(c, id(4), 1), 1e-9, "second waiter: still the next round with two slots");
        assertEquals(2 * s, r.expectedWait(c, 1), 1e-9, "an outsider is behind both waiters");
    }

    @Test
    void narrowPassageKeepsArrivalOrderUntilAGap() {
        Reservations r = new Reservations();
        assertEquals(100, r.passage(W, id(1), 100, 5));
        assertEquals(100, r.passage(W, id(1), 104, 5));
        assertEquals(100, r.passageOf(W, id(1), 105));
        assertEquals(Long.MAX_VALUE, r.passageOf(W, id(1), 110));
        assertEquals(111, r.passage(W, id(1), 111, 5));
        assertEquals(112, r.passage(OTHER, id(1), 112, 5), "another world is a new passage");
    }

    @Test
    void bodiesIndexFeetColumnsWithinRange() {
        Reservations r = new Reservations();
        var b = r.publishBodies(W, 7, List.of(new Reservations.Body(id(1), 0.5, 64, 0.5), new Reservations.Body(id(2), 30.5, 64, 0.5)));
        assertEquals(b, r.bodies(W));
        assertNotNull(b.at(0, 64, 0, 1, id(9), 0, 64, 0, 256));
        assertNotNull(b.at(0, 65, 0, 1, id(9), 0, 64, 0, 256));
        assertNull(b.at(0, 66, 0, 1, id(9), 0, 64, 0, 256));
        assertNull(b.at(0, 64, 0, 1, id(1), 0, 64, 0, 256), "self is not a body in the way");
        assertNull(b.at(30, 64, 0, 1, id(9), 0, 64, 0, 256), "beyond 16 blocks of the searcher");
    }
}
