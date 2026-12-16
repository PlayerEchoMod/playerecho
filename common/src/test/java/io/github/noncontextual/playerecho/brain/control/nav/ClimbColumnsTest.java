package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 爬回去的柱子列（docs/design/climb_back.md）：候选列、按块数判做不到、两两不挨着的认领、柱子路 */
class ClimbColumnsTest {
    static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3);

    /** 地面 y < 0（脚高 0）；一条悬空的路：脚高 20，x 0..10，z 0..2 */
    static PathSearchTest.Grid road() {
        return new PathSearchTest.Grid().box(0, 19, 0, 10, 19, 2, Cell.SOLID);
    }

    static long[] cands(BlockGrid g) {
        return ClimbColumns.scan(g, null, Moves.pack(5, 20, 1));
    }

    @Test
    void candidatesSitBesideTheDeckNeverUnderIt() {
        long[] c = cands(road());
        assertTrue(c.length > 0);
        for (long v : c) {
            int x = Moves.unpackX(v), y = Moves.unpackY(v), z = Moves.unpackZ(v);
            assertEquals(20, y);
            assertFalse(x >= 0 && x <= 10 && z >= 0 && z <= 2, "column under the road at " + x + "," + z);
            assertTrue(Math.max(Math.max(-x, x - 10), Math.max(-z, z - 2)) <= 2, "column more than 2 off the road at " + x + "," + z);
        }
    }

    @Test
    void nearestAdjacentColumnWithEnoughBlocks() {
        var g = road();
        var t = new ClimbColumns();
        // 兵在路南 20 格的地面上
        var ch = t.choose(g, "w", A, cands(g), 5.5, 0, 22.5, 3, 64, k -> false, 0);
        assertNotNull(ch.column());
        var col = ch.column();
        assertEquals(3, col.z(), "the column right beside the road edge on the soldier's side");
        assertEquals(0, col.baseY());
        assertEquals(20, col.topY());
        assertEquals(1, col.ring());
        assertEquals(20, col.need());
        // 第二名站在同一处：拿到的列与第一根不共边也不共角
        var ch2 = t.choose(g, "w", B, cands(g), 5.5, 0, 22.5, 3, 64, k -> false, 0);
        assertNotNull(ch2.column());
        assertTrue(Math.max(Math.abs(ch2.column().x() - col.x()), Math.abs(ch2.column().z() - col.z())) >= 2);
    }

    @Test
    void notEnoughBlocksIsInfeasibleUpFront() {
        var g = road();
        var t = new ClimbColumns();
        var ch = t.choose(g, "w", A, cands(g), 5.5, 0, 22.5, 3, 16, k -> false, 0);
        assertNull(ch.column());
        assertEquals(4, ch.shortBy());
        assertNotNull(ch.nearest());
        assertFalse(ch.busy());
    }

    /** 高差 130（录像 15_22_21 的屋顶）：是一根要 130 块的列，块不够 = SHORT（报首领），块够就选上；原来往下只看 64 格，判成没有列 */
    @Test
    void tallRiseIsARealColumn() {
        var g = new PathSearchTest.Grid().box(0, 129, 0, 10, 129, 2, Cell.SOLID);
        long[] c = ClimbColumns.scan(g, null, Moves.pack(5, 130, 1));
        var t = new ClimbColumns();
        var ch = t.choose(g, "w", A, c, 5.5, 0, 22.5, 3, 64, k -> false, 0);
        for (int i = 0; i < 64 && ch.status() == ClimbColumns.Status.PENDING; i++) ch = t.choose(g, "w", A, c, 5.5, 0, 22.5, 3, 64, k -> false, 0);
        assertEquals(ClimbColumns.Status.SHORT, ch.status());
        assertEquals(66, ch.shortBy());
        var ok = t.choose(g, "w", B, c, 5.5, 0, 22.5, 3, 200, k -> false, 0);
        assertEquals(ClimbColumns.Status.FOUND, ok.status());
        assertEquals(130, ok.column().need());
    }

    /** 路下一圈都是水（列脚过水，放不了块）：NONE（做不到），不是 BUSY（排队） */
    @Test
    void waterUnderEveryColumnIsNoneNotQueued() {
        var g = road().box(-3, 0, -3, 13, 0, 5, Cell.OPEN | Cell.WATER);
        long[] c = cands(g);
        assertTrue(c.length > 0, "the deck still has candidate cells beside it");
        var t = new ClimbColumns();
        var ch = t.choose(g, "w", A, c, 5.5, 0, 22.5, 3, 64, k -> false, 0);
        for (int i = 0; i < 64 && ch.status() == ClimbColumns.Status.PENDING; i++) ch = t.choose(g, "w", A, c, 5.5, 0, 22.5, 3, 64, k -> false, 0);
        assertEquals(ClimbColumns.Status.NONE, ch.status());
        assertFalse(ch.busy());
        assertNull(ch.nearest());
    }

    /** 一根都不成列时每次选列最多新核 VALIDATE_MAX 根（往下看的格数有上限），核过的按首领记住：第二名直接拿到 NONE，不再往下看 */
    @Test
    void rejectedCandidatesCountTowardTheValidationLimit() {
        var base = road().box(-3, 0, -3, 13, 0, 5, Cell.OPEN | Cell.WATER);
        long[] reads = {0};
        BlockGrid g = new BlockGrid() {
            @Override
            public int cell(int x, int y, int z) {
                reads[0]++;
                return base.cell(x, y, z);
            }

            @Override
            public int breakTicks(int x, int y, int z) {
                return base.breakTicks(x, y, z);
            }

            @Override
            public boolean hasBlocks() {
                return true;
            }
        };
        long[] c = ClimbColumns.scan(base, null, Moves.pack(5, 20, 1));
        var t = new ClimbColumns();
        Object site = new Object();
        int calls = 0;
        ClimbColumns.Choice ch;
        long worst = 0;
        do {
            reads[0] = 0;
            ch = t.choose(g, site, "w", A, c, 5.5, 0, 22.5, 3, 64, k -> false, 0);
            worst = Math.max(worst, reads[0]);
            calls++;
        } while (ch.status() == ClimbColumns.Status.PENDING && calls < 200);
        assertEquals(ClimbColumns.Status.NONE, ch.status());
        assertTrue(calls >= (c.length + ClimbColumns.VALIDATE_MAX - 1) / ClimbColumns.VALIDATE_MAX - 1, "work is spread over several calls");
        // 每根：deckOf ≤ 25 格 standable + 往下 ≤ 20 格（这里地面在 0）+ 排序时的 ringPenalty（4 格 × 全部候选）
        assertTrue(worst <= (long) c.length * 4 * 40 + ClimbColumns.VALIDATE_MAX * 200L, "reads per call " + worst);
        reads[0] = 0;
        var again = t.choose(g, site, "w", B, c, 5.5, 0, 22.5, 3, 64, k -> false, 0);
        assertEquals(ClimbColumns.Status.NONE, again.status(), "the shared memory answers the second soldier at once");
    }

    /** 块数够的列被别人挨着占着才是 BUSY；占着的是块不够的列不算 */
    @Test
    void busyOnlyForTakenColumnsWithEnoughBlocks() {
        var g = road();
        var t = new ClimbColumns();
        long[] c = cands(g);
        // 别人占满路南边（z = 3..4）每隔一格
        for (int x = -2; x <= 12; x += 2) t.claim("w", B, x, 3, 0);
        var ch = t.choose(g, "w", A, c, 5.5, 0, 22.5, 3, 64, k -> false, 0);
        assertNotEquals(ClimbColumns.Status.BUSY, ch.status(), "other sides are free");
    }

    @Test
    void walkRouteWorthIt() {
        // 40 格高、20 格远：垫上去约 20 × 3.6 + 40 × (JUMP_UP + 10) tick
        double pillar = ClimbColumns.pillarTicks(20, 40);
        assertTrue(ClimbColumns.walkWorth(pillar, 20, 40, true));
        assertFalse(ClimbColumns.walkWorth(pillar * 3, 20, 40, true), "a far staircase loses to pillaring");
        assertTrue(ClimbColumns.walkWorth(pillar * 10, 20, 40, false), "no blocks: any walk route");
    }

    @Test
    void clearAboveSeesALid() {
        var g = road();
        assertTrue(ClimbColumns.clearAbove(g, 5, 8, 3, 20));
        g.set(5, 10, 3, Cell.SOLID);
        assertFalse(ClimbColumns.clearAbove(g, 5, 8, 3, 20));
    }

    /** 首领站在 1 × 1 柱顶：斜角的列是 ring 2，搭过去的那一格与柱顶格正交相邻；合成路最后一步就是这一块 BRIDGE */
    @Test
    void diagonalColumnBridgesToAnOrthogonalNeighbourOfTheDeck() {
        var g = new PathSearchTest.Grid().box(0, 0, 0, 0, 8, 0, Cell.SOLID);
        int[] d = ClimbColumns.deckOf(g, Moves.pack(1, 9, 1));
        assertNotNull(d);
        assertEquals(2, d[2]);
        assertEquals(0, d[0]);
        assertEquals(0, d[1]);
        assertEquals(1, Math.abs(d[3] - 0) + Math.abs(d[4] - 0), "bridge cell is orthogonally beside the deck cell");
        assertEquals(1, Math.abs(d[3] - 1) + Math.abs(d[4] - 1), "bridge cell is orthogonally beside the column");
        var col = ClimbColumns.column(g, Moves.pack(1, 9, 1), d);
        assertNotNull(col);
        assertEquals(10, col.need());
        Path p = ClimbColumns.pillar(col, 0);
        var last = p.get(p.size() - 1);
        assertEquals(Moves.Kind.BRIDGE, last.kind());
        assertEquals(col.bx(), last.x());
        assertEquals(col.bz(), last.z());
        assertEquals(9, last.y());
        assertEquals(Moves.pack(col.bx(), 8, col.bz()), last.edits()[0]);
        assertNull(ClimbColumns.deckOf(g, Moves.pack(2, 9, 1)), "a deck two across and one over has no single bridge cell");
    }

    @Test
    void claimsExpireAndRelease() {
        var t = new ClimbColumns();
        t.claim("w", A, 5, 3, 0);
        assertFalse(t.free("w", B, 6, 4, 10));
        assertTrue(t.free("w", B, 7, 3, 10));
        assertTrue(t.free("w", A, 6, 4, 10), "own claim does not block");
        assertTrue(t.free("w", B, 6, 4, ClimbColumns.TTL + 1), "an unrenewed claim lapses");
        t.claim("w", A, 5, 3, 100);
        t.release(A);
        assertTrue(t.free("w", C, 5, 3, 100));
    }

    @Test
    void halfBuiltPillarIsNotAColumnBase() {
        // 别人垫了一半（5 格高）的柱子：站不上去，不当列脚
        var g = road().box(5, 0, 3, 5, 4, 3, Cell.SOLID);
        var col = ClimbColumns.column(g, Moves.pack(5, 20, 3), new int[]{5, 2, 1});
        assertNull(col);
    }

    @Test
    void pillarPathIsOnePlacementPerLevel() {
        Path p = ClimbColumns.pillar(4, 7, 9, 12);
        assertTrue(p.complete());
        assertEquals(6, p.size());
        assertEquals(Moves.Kind.START, p.get(0).kind());
        for (int i = 1; i < p.size(); i++) {
            assertEquals(Moves.Kind.PILLAR, p.get(i).kind());
            assertEquals(7 + i, p.get(i).y());
            assertEquals(Moves.pack(4, 7 + i - 1, 9), p.get(i).edits()[0]);
        }
    }
}
