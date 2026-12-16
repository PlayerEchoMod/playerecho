package io.github.noncontextual.playerecho.brain.control.route;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** docs/design/nav_batch3.md §4 Q1 waiterLane：持有者的道、等的兵让道 */
class ClimbLaneTest {
    private static final UUID H = new UUID(0, 1), W1 = new UUID(0, 2), W2 = new UUID(0, 3);

    /** 一处（0, 0, 0）、名额 1：H 先请求拿到名额，W1、W2 等 */
    private static ClimbSlotTable table() {
        var t = new ClimbSlotTable();
        assertTrue(t.request("w", 0, 0, 0, H, 7, 0, 64, 1, 0));
        assertFalse(t.request("w", 0, 0, 0, W1, 8, 0, 64, 1, 0));
        assertFalse(t.request("w", 0, 0, 0, W2, 9, 0, 64, 1, 0));
        return t;
    }

    @Test void closestPointOnAPolyline() {
        double[] lane = {7, 0, 3, 0, 3, 2};
        var h = ClimbSlotTable.closest(lane, 5, 1);
        assertEquals(5, h.cx(), 1e-9);
        assertEquals(0, h.cz(), 1e-9);
        assertEquals(1, h.dist(), 1e-9);
        assertEquals(-1, h.dx(), 1e-9, "segment direction from the ring toward the column");
        var end = ClimbSlotTable.closest(lane, 2, 3);
        assertEquals(3, end.cx(), 1e-9);
        assertEquals(2, end.cz(), 1e-9);
        assertNull(ClimbSlotTable.closest(new double[]{1, 1, 1, 1}, 0, 0), "degenerate");
    }

    @Test void asideIsPerpendicularOnTheWaitersSide() {
        var h = ClimbSlotTable.closest(new double[]{7, 0, 3, 0}, 5, 1);
        double[] to = ClimbSlotTable.aside(h, 5, 1, 2.5, true);
        assertEquals(5, to[0], 1e-9);
        assertEquals(2.5, to[1], 1e-9);
        var on = ClimbSlotTable.closest(new double[]{7, 0, 3, 0}, 5, 0);
        double[] l = ClimbSlotTable.aside(on, 5, 0, 2.5, true), r = ClimbSlotTable.aside(on, 5, 0, 2.5, false);
        assertEquals(-l[1], r[1], 1e-9, "on the centre line: left and right by the id bit");
        assertEquals(2.5, Math.abs(l[1]), 1e-9);
    }

    @Test void waitersSeeOnlyFreshLanesOfCurrentHolders() {
        var t = table();
        t.lane(H, new double[]{7, 0, 2, 0}, 0);
        t.lane(W1, new double[]{0, 7, 0, 2}, 0);
        assertNotNull(t.laneNear(W1, 5, 1, ClimbSlotTable.LANE_HALF, 5), "1 from H's lane");
        assertNull(t.laneNear(W1, 0, 5, ClimbSlotTable.LANE_HALF, 5), "W1's own 'lane' was never registered (not a holder)");
        assertNull(t.laneNear(W1, 5, 2, ClimbSlotTable.LANE_HALF, 5), "2 from the lane");
        assertNull(t.laneNear(H, 5, 1, ClimbSlotTable.LANE_HALF, 5), "a holder does not dodge its own lane");
        assertNull(t.laneNear(W1, 5, 1, ClimbSlotTable.LANE_HALF, ClimbSlotTable.TTL + 1), "not refreshed for TTL ticks");
        t.release(H);
        assertNull(t.laneNear(W1, 5, 1, ClimbSlotTable.LANE_HALF, 5), "released holder: lane gone");
        t.clear();
        assertNull(t.laneNear(W2, 5, 1, ClimbSlotTable.LANE_HALF, 5));
    }
}
