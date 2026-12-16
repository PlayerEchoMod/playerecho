package io.github.noncontextual.playerecho.brain.control.route;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** N4 搭上去名额表（docs/design/nav_backoff.md §6） */
class ClimbSlotTableTest {
    private static final String W = "minecraft:overworld";

    private static UUID id(int n) {
        return new UUID(0, n);
    }

    private static boolean ask(ClimbSlotTable t, int n, double dist, int now) {
        return t.request(W, 0, 90, 0, id(n), dist, 70, 64, 2, now);
    }

    /** 不超过名额数的一组：当场都给 */
    @Test
    void groupWithinSlotsAllGetOneImmediately() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(ask(t, 1, 20, 0));
        assertTrue(ask(t, 2, 5, 0));
        assertEquals(2, t.holders(W, 0, 90, 0));
    }

    /** 名额满了等；空出来先给最近的那名（不论谁先请求） */
    @Test
    void freedSlotGoesToTheNearestWaiter() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(ask(t, 1, 10, 0));
        assertTrue(ask(t, 2, 10, 0));
        assertFalse(ask(t, 3, 30, 1));
        assertFalse(ask(t, 4, 8, 1));
        t.release(id(1));
        assertFalse(ask(t, 3, 30, 2), "the far waiter asks first but the near one is ahead");
        assertTrue(ask(t, 4, 8, 2));
        assertFalse(ask(t, 3, 30, 3));
    }

    /** 距离相同按 UUID 小的先 */
    @Test
    void tiesGoToTheSmallerId() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(ask(t, 1, 10, 0));
        assertTrue(ask(t, 2, 10, 0));
        assertFalse(ask(t, 9, 12, 1));
        assertFalse(ask(t, 5, 12, 1));
        t.release(id(2));
        assertFalse(ask(t, 9, 12, 2));
        assertTrue(ask(t, 5, 12, 2));
    }

    /** 持有者 TTL tick 不请求（死了、换了命令）：名额回来 */
    @Test
    void silentHolderExpires() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(ask(t, 1, 10, 0));
        assertTrue(ask(t, 2, 10, 0));
        assertFalse(ask(t, 3, 10, 5));
        for (int now = 6; now <= ClimbSlotTable.TTL + 1; now++) assertTrue(ask(t, 2, 10, now));
        assertTrue(ask(t, 3, 10, ClimbSlotTable.TTL + 1));
        assertFalse(t.holds(id(1)));
    }

    /** 去处挪出 4 格：旧处的名额放掉，新处重新请求 */
    @Test
    void movingToAnotherRegionReleasesTheOldSlot() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(ask(t, 1, 10, 0));
        assertTrue(ask(t, 2, 10, 0));
        assertTrue(t.request(W, 4, 90, 0, id(2), 10, 70, 64, 2, 1), "4 blocks over is the same place");
        assertEquals(2, t.holders(W, 0, 90, 0));
        assertTrue(t.request(W, 10, 90, 0, id(2), 10, 70, 64, 2, 2));
        assertEquals(1, t.holders(W, 0, 90, 0));
        assertTrue(ask(t, 3, 10, 3));
        assertFalse(t.request("minecraft:the_nether", 0, 90, 0, id(9), 10, 70, 64, 0, 3), "worlds are separate regions");
    }

    /** 200 tick 没进展且有人等：收回给等的人，收回的 200 tick 内不再给 */
    @Test
    void stalledHolderYieldsOnlyWhenSomeoneWaits() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(ask(t, 1, 10, 0));
        assertTrue(ask(t, 2, 10, 0));
        for (int now = 10; now <= ClimbSlotTable.STALL + 10; now += 10) {
            assertTrue(ask(t, 1, 10, now));
            assertTrue(t.request(W, 0, 90, 0, id(2), 10, 70 + now / 10, 64, 2, now), "climbing is progress");
        }
        int now = ClimbSlotTable.STALL + 20;
        assertTrue(ask(t, 1, 10, now), "no one waits: keeps the slot");
        assertFalse(ask(t, 3, 30, now));
        assertFalse(ask(t, 1, 10, now + 1), "someone waits: stalled holder yields");
        assertTrue(ask(t, 3, 30, now + 2));
        assertFalse(ask(t, 1, 10, now + 3));
        assertTrue(t.request(W, 0, 90, 0, id(2), 10, 70 + now, 64, 2, now + 3));
    }

    /** 方块少了、离目的地近了也算进展 */
    @Test
    void placingBlocksOrClosingInIsProgress() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(t.request(W, 0, 90, 0, id(1), 20, 70, 64, 1, 0));
        for (int now = 10; now <= 400; now += 10) {
            assertTrue(t.request(W, 0, 90, 0, id(1), 20, 70, 64 - now / 10, 1, now));
            assertFalse(t.request(W, 0, 90, 0, id(2), 5, 70, 64, 1, now));
        }
    }

    /** N5：搭不上去当场让出，200 tick 内不再拿（没人等也一样）；名额给下一名 */
    @Test
    void failedChainYieldsAtOnceEvenWithNobodyWaiting() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(ask(t, 1, 10, 0));
        assertTrue(t.yieldSlot(id(1), 5));
        assertFalse(t.holds(id(1)));
        assertFalse(ask(t, 1, 10, 6), "cooldown even though a slot is free");
        assertTrue(ask(t, 2, 30, 6));
        assertFalse(ask(t, 1, 10, 5 + ClimbSlotTable.STALL - 1));
        assertTrue(ask(t, 1, 10, 5 + ClimbSlotTable.STALL));
        assertFalse(t.yieldSlot(id(9), 0), "not a holder");
        assertFalse(t.othersWaiting(id(2), 210), "the only other one is the holder that yielded, now granted");
    }

    @Test
    void clearForgetsEverything() {
        ClimbSlotTable t = new ClimbSlotTable();
        assertTrue(ask(t, 1, 10, 0));
        t.clear();
        assertFalse(t.holds(id(1)));
        assertEquals(0, t.holders(W, 0, 90, 0));
    }
}
