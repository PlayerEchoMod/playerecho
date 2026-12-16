package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** N3 接回原路（docs/design/nav_backoff.md §3） */
class PathReuseTest {
    /** 走两格到柱子列 (2,0,0)，垫两格，朝首领那格搭一块 */
    private static Path climb() {
        return new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null),
                new Path.Step(1, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 0, Moves.Kind.WALK, null),
                new Path.Step(2, 1, 0, Moves.Kind.PILLAR, new long[]{Moves.pack(2, 0, 0)}),
                new Path.Step(2, 2, 0, Moves.Kind.PILLAR, new long[]{Moves.pack(2, 1, 0)}),
                new Path.Step(3, 2, 0, Moves.Kind.BRIDGE, new long[]{Moves.pack(3, 1, 0)})), true);
    }

    @Test
    void entryIsTheCellBeforeTheFirstEdit() {
        assertEquals(2, PathReuse.entry(climb()));
        Path walk = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.WALK, null)), true);
        assertEquals(-1, PathReuse.entry(walk));
        Path edgeFirst = new Path(List.of(new Path.Step(0, 0, 0, Moves.Kind.START, null), new Path.Step(1, 0, 0, Moves.Kind.BRIDGE, new long[]{Moves.pack(1, -1, 0)})), true);
        assertEquals(0, PathReuse.entry(edgeFirst));
    }

    /** 被挤到 (4,0,3)：新路头从脚下走到 (2,0,0)，接上原路的垫柱与搭路，每一步原样保留 */
    @Test
    void spliceKeepsTheOldEditsAfterTheNewHead() {
        Path old = climb();
        Path head = new Path(List.of(new Path.Step(4, 0, 3, Moves.Kind.START, null), new Path.Step(3, 0, 2, Moves.Kind.WALK, null),
                new Path.Step(2, 0, 1, Moves.Kind.WALK, null), new Path.Step(2, 0, 0, Moves.Kind.WALK, null)), true);
        Path joined = PathReuse.splice(head, old, 2);
        assertTrue(joined.complete());
        assertEquals(4 + 3, joined.size());
        assertEquals(head.get(0), joined.get(0));
        assertEquals(old.get(3), joined.get(4));
        assertEquals(old.last(), joined.last());
        assertEquals(2, PathReuse.entry(joined) - 1, "the first edit is now right after the new head");
    }

    /** 兵正站在入口格：路头只有起点那一格 */
    @Test
    void standingOnTheEntryGivesTheOldTail() {
        Path old = climb();
        Path head = new Path(List.of(new Path.Step(2, 0, 0, Moves.Kind.START, null)), true);
        Path joined = PathReuse.splice(head, old, 2);
        assertEquals(4, joined.size());
        assertEquals(Moves.Kind.PILLAR, joined.get(1).kind());
    }

    @Test
    void aHeadEndingElsewhereIsRejected() {
        Path head = new Path(List.of(new Path.Step(4, 0, 3, Moves.Kind.START, null), new Path.Step(3, 0, 0, Moves.Kind.WALK, null)), true);
        assertThrows(IllegalArgumentException.class, () -> PathReuse.splice(head, climb(), 2));
    }
}
