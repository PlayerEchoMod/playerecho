package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** AC-END-16 单元：门边作战平台（design/end_campaign.md §2.6）的环格、分段分配、宽度与打龙站位半径 */
class PortalRingTest {
    private static long key(int dx, int dz) {
        return ((long) dx << 32) ^ (dz & 0xffffffffL);
    }

    /** 碗沿一圈 + 已搭的环格 */
    private static PortalRing.Solid solid(Set<Long> placed) {
        return (dx, dz) -> PortalRing.rim(dx, dz) || placed.contains(key(dx, dz));
    }

    @Test
    void cellsCoverRadiusFourToSevenOutsideTheRim() {
        assertFalse(PortalRing.CELLS.isEmpty());
        double last = 0;
        Set<Integer> segs = new HashSet<>();
        for (int[] c : PortalRing.CELLS) {
            double r = PortalRing.r(c[0], c[1]);
            assertTrue(r >= 3.5 && r <= 7.5, "r " + r);
            assertFalse(PortalRing.rim(c[0], c[1]));
            assertTrue(r >= last, "sorted inner first");
            last = r;
            segs.add(PortalRing.segment(c[0], c[1]));
        }
        assertEquals(PortalRing.SEGMENTS, segs.size());
        assertTrue(PortalRing.rim(3, 0) && PortalRing.rim(2, 2) && !PortalRing.rim(2, 1), "vanilla rim 2.5 <= r < 3.5");
        assertTrue(PortalRing.inRing(4, 0) && PortalRing.inRing(7, 0) && !PortalRing.inRing(8, 0) && !PortalRing.inRing(3, 0));
        assertEquals(0, PortalRing.segment(1, 0.01));
        assertEquals(2, PortalRing.segment(-0.01, 1));
        assertEquals(PortalRing.SEGMENTS - 1, PortalRing.segment(1, -0.01));
    }

    @Test
    void widthCountsFullLayersPerSegment() {
        Set<Long> placed = new HashSet<>();
        PortalRing.Solid s = solid(placed);
        assertEquals(0, maxWidth(s));
        for (int[] c : PortalRing.CELLS) if (PortalRing.segment(c[0], c[1]) == 0 && PortalRing.r(c[0], c[1]) <= 6.5) placed.add(key(c[0], c[1]));
        assertEquals(3, PortalRing.segmentWidth(0, s));
        assertEquals(0, PortalRing.segmentWidth(1, s));
        assertEquals(3, maxWidth(s));
        assertTrue(PortalRing.missing(0, s) > 0, "layer 4 still open");
        for (int[] c : PortalRing.CELLS) if (PortalRing.segment(c[0], c[1]) == 0) placed.add(key(c[0], c[1]));
        assertEquals(PortalRing.WIDTH, PortalRing.segmentWidth(0, s));
        assertEquals(0, PortalRing.missing(0, s));
    }

    @Test
    void segmentsGoByArrivalFromTheEntranceOnePerUnit() {
        PortalRing.Table t = new PortalRing.Table();
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);
        // 第一名从 +x 方向（方位 10°）进来：段按离 10° 的方位差排，0（22.5°）最近，然后 7（337.5°）、1（67.5°）
        assertEquals(0, t.arrive(a, 10));
        assertEquals(1, t.arrive(b, 200));
        assertEquals(0, t.arrive(a, 300), "arrival rank kept");
        int[] order = t.order();
        assertEquals(0, order[0]);
        assertEquals(7, order[1]);
        assertEquals(1, order[2]);
        assertEquals(4, order[7]);
        assertEquals(0, t.claim(a, 100, s -> true));
        assertEquals(7, t.claim(b, 100, s -> true), "next unit takes the next arc, not the same one");
        assertEquals(0, t.claim(a, 101, s -> true), "keeps its arc while it has work");
        t.arrive(c, 0);
        assertEquals(1, t.claim(c, 101, s -> true));
        // a 的段搭完：放掉，按顺序（0, 7, 1, 6, …）领下一个没人领的
        assertEquals(6, t.claim(a, 102, s -> s != 0));
        assertNull(t.owner(0, 102));
        // b 不续（掉下去 / 去打龙）超过 TTL：它的段让给别人
        assertEquals(c, t.owner(1, 102));
        UUID d = new UUID(0, 4);
        t.arrive(d, 0);
        assertEquals(2, t.claim(d, 120, s -> s != 0), "7 / 1 / 6 still held within TTL");
        UUID e = new UUID(0, 5);
        t.arrive(e, 0);
        assertEquals(7, t.claim(e, 100 + PortalRing.Table.TTL + 1, s -> s == 7), "stale owner released");
        assertEquals(-1, t.held(b, 100 + PortalRing.Table.TTL + 1));
        assertEquals(-1, t.claim(e, 200, s -> false));
        assertEquals(-1, t.held(e, 200));
    }

    /**
     * 6 名兵依次到（间隔 5 tick），每 tick 每人在领的段里搭一格（最内层、四邻有能站的格）：任何时刻一段至多一人；整圈搭完；
     * 先有一段宽 3 层，比整圈搭完早
     */
    @Test
    void buildersFillTheWholeRingWithoutSharingAnArc() {
        Set<Long> placed = new HashSet<>();
        PortalRing.Solid s = solid(placed);
        PortalRing.Table t = new PortalRing.Table();
        List<UUID> units = new ArrayList<>();
        for (int i = 0; i < 6; i++) units.add(new UUID(1, i));
        int wideAt = -1, doneAt = -1;
        for (int tick = 0; tick < 400 && doneAt < 0; tick++) {
            for (int i = 0; i < units.size(); i++) {
                if (tick < i * 5) continue;
                UUID u = units.get(i);
                t.arrive(u, 15 + i * 3);
                int[] pick = new int[2];
                int seg = t.claim(u, tick, k -> {
                    int[] c = next(k, s);
                    if (c != null) {
                        pick[0] = c[0];
                        pick[1] = c[1];
                    }
                    return c != null;
                });
                if (seg >= 0) placed.add(key(pick[0], pick[1]));
            }
            Set<UUID> owners = new HashSet<>();
            int held = 0;
            for (int k = 0; k < PortalRing.SEGMENTS; k++) {
                UUID o = t.owner(k, tick);
                if (o == null) continue;
                held++;
                owners.add(o);
            }
            assertEquals(held, owners.size(), "one arc per unit at tick " + tick);
            if (wideAt < 0 && maxWidth(s) >= PortalRing.MIN_WIDTH) wideAt = tick;
            if (placed.size() == PortalRing.CELLS.size()) doneAt = tick;
        }
        assertTrue(doneAt >= 0, "ring finished, placed " + placed.size() + " / " + PortalRing.CELLS.size());
        assertTrue(wideAt >= 0 && wideAt < doneAt, "a 3-wide arc before the whole ring (" + wideAt + " vs " + doneAt + ")");
        for (int k = 0; k < PortalRing.SEGMENTS; k++) assertEquals(PortalRing.WIDTH, PortalRing.segmentWidth(k, s));
    }

    /** 段 k 里最内层、四邻有能站的格的环格；没有为 null */
    private static int[] next(int k, PortalRing.Solid s) {
        for (int[] c : PortalRing.CELLS) {
            if (PortalRing.segment(c[0], c[1]) != k || s.at(c[0], c[1])) continue;
            if (s.at(c[0] + 1, c[1]) || s.at(c[0] - 1, c[1]) || s.at(c[0], c[1] + 1) || s.at(c[0], c[1] - 1)) return c;
        }
        return null;
    }

    @Test
    void stanceStaysOneBlockInsideTheBuiltArcAndPullsInOnTheChargeSide() {
        Set<Long> placed = new HashSet<>();
        PortalRing.Solid s = solid(placed);
        // 只有碗沿与一条 1 宽的进门桥：这一段宽 0，站位在碗沿上（下限 3），不上桥
        for (int x = 4; x <= 11; x++) placed.add(key(x, 0));
        assertEquals(0, PortalRing.segmentWidth(0, s));
        assertEquals(PortalRing.FLOOR_R, PortalRing.stanceRadius(PortalRing.INNER + PortalRing.segmentWidth(0, s), false), 1e-9);
        for (int[] c : PortalRing.CELLS) if (PortalRing.segment(c[0], c[1]) == 0 && PortalRing.r(c[0], c[1]) <= 6.5) placed.add(key(c[0], c[1]));
        assertEquals(5.5, PortalRing.stanceRadius(PortalRing.INNER + PortalRing.segmentWidth(0, s), false), 1e-9, "3 layers built: 1 inside r 6.5");
        for (int[] c : PortalRing.CELLS) placed.add(key(c[0], c[1]));
        assertEquals(6.5, PortalRing.stanceRadius(PortalRing.INNER + PortalRing.segmentWidth(0, s), false), 1e-9);
        assertEquals(PortalRing.PULL_R, PortalRing.stanceRadius(PortalRing.OUTER, true), 1e-9);
        double[] c = PortalRing.clamp(9, 0, 6.5);
        assertEquals(6.5, c[0], 1e-9);
        assertEquals(0, c[1], 1e-9);
        double[] in = PortalRing.clamp(2, 1, 6.5);
        assertEquals(2, in[0], 1e-9, "inside stays put");
        assertEquals(60, Angles.absDiffWithOffset(330, 30), 1e-9);
    }

    /** 各段宽度里最大的 */
    private static int maxWidth(PortalRing.Solid solid) {
        return java.util.stream.IntStream.range(0, PortalRing.SEGMENTS).map(s -> PortalRing.segmentWidth(s, solid)).max().orElse(0);
    }
}
