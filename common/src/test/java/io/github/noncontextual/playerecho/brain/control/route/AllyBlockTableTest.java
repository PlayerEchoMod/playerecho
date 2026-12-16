package io.github.noncontextual.playerecho.brain.control.route;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static io.github.noncontextual.playerecho.brain.control.route.AllyBlockTable.Verdict.*;
import static org.junit.jupiter.api.Assertions.*;

/** docs/design/nav_batch3.md §3 D1 keepAllyBlocks：谁放的、保护多久 */
class AllyBlockTableTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2);
    private static final String W = "w", SIDE = "null|", OTHER = "jamato|";
    private static final Object END_STONE = "end_stone", DIRT = "dirt";

    @Test void anAllysBlockIsKeptWhileItsPathRunsOrForTtlTicks() {
        var t = new AllyBlockTable();
        t.active(A, 1);
        assertTrue(t.record(W, 7L, A, SIDE, END_STONE, 1, 100));
        assertEquals(ALLY, t.verdict(W, 7L, B, SIDE, 100));
        assertEquals(ALLY, t.verdict(W, 7L, B, SIDE, 100 + AllyBlockTable.TTL + 50), "the placing path is still A's active path");
        t.active(A, 2);
        assertEquals(ALLY, t.verdict(W, 7L, B, SIDE, 100 + AllyBlockTable.TTL), "within TTL of placing");
        assertEquals(FREE, t.verdict(W, 7L, B, SIDE, 100 + AllyBlockTable.TTL + 1), "old and A has moved on");
    }

    @Test void ownBlocksOnlyWhileThePlacingPathRuns() {
        var t = new AllyBlockTable();
        t.active(A, 3);
        t.record(W, 7L, A, SIDE, END_STONE, 3, 0);
        assertEquals(OWN, t.verdict(W, 7L, A, SIDE, 1), "mid-climb: not its own pillar");
        t.active(A, AllyBlockTable.NO_PATH);
        assertEquals(FREE, t.verdict(W, 7L, A, SIDE, 2), "path dropped");
        t.active(A, 4);
        assertEquals(FREE, t.verdict(W, 7L, A, SIDE, 3), "a new path");
    }

    @Test void otherSidesAndUnknownCellsAreFree() {
        var t = new AllyBlockTable();
        t.active(A, 1);
        t.record(W, 7L, A, SIDE, END_STONE, 1, 0);
        assertEquals(FREE, t.verdict(W, 7L, B, OTHER, 1), "an enemy's block");
        assertEquals(FREE, t.verdict(W, 8L, B, SIDE, 1));
        assertEquals(FREE, t.verdict("nether", 7L, B, SIDE, 1));
    }

    @Test void theFirstPlacerKeepsTheRecordUntilTheBlockChanges() {
        var t = new AllyBlockTable();
        assertTrue(t.record(W, 7L, A, SIDE, END_STONE, 1, 0));
        assertFalse(t.record(W, 7L, B, SIDE, END_STONE, 1, 5), "same block: earliest owner stays");
        assertEquals(A, t.owner(W, 7L));
        assertTrue(t.record(W, 7L, B, SIDE, DIRT, 1, 6), "a different block replaces the record");
        assertEquals(B, t.owner(W, 7L));
        assertEquals(1, t.size());
        t.drop(W, 7L);
        assertTrue(t.isEmpty());
        assertNull(t.block(W, 7L));
    }

    @Test void sweepDropsOldRecordsWhosePathEnded() {
        var t = new AllyBlockTable();
        t.active(A, 1);
        t.active(B, 1);
        t.record(W, 1L, A, SIDE, END_STONE, 1, 0);
        t.record(W, 2L, B, SIDE, END_STONE, 1, 0);
        t.active(A, 2);
        t.sweep(AllyBlockTable.TTL + 1);
        assertNull(t.block(W, 1L), "A moved on");
        assertNotNull(t.block(W, 2L), "B is still on the placing path");
        assertEquals(1, t.size());
        t.clear();
        assertTrue(t.isEmpty());
        assertEquals(FREE, t.verdict(W, 2L, A, SIDE, 0));
    }
}
