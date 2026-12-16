package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** docs/design/nav_batch3.md §1 R1 walkRejoin */
class WalkRejoinTest {
    /** 沿 x 的直线走路路 0..n−1（y 0），complete 照给 */
    private static Path line(int n, boolean complete) {
        List<Path.Step> s = new ArrayList<>();
        for (int x = 0; x < n; x++) s.add(new Path.Step(x, 0, 0, x == 0 ? Moves.Kind.START : Moves.Kind.WALK, null));
        return new Path(List.copyOf(s), complete);
    }

    @Test void sameGoalIsWithinFourBlocks() {
        Goal g = new Goal(100, 0, 0, 2);
        assertTrue(WalkRejoin.sameGoal(g, new Goal(103, 0, 2, 2)), "3.6");
        assertFalse(WalkRejoin.sameGoal(g, new Goal(104, 1, 1, 2)), "4.2");
    }

    @Test void refuseReasons() {
        Goal g = new Goal(100, 0, 0, 2);
        assertNull(WalkRejoin.refuse(500, 400, Integer.MIN_VALUE, g, g));
        assertEquals("ttl", WalkRejoin.refuse(400 + WalkRejoin.TTL + 1, 400, Integer.MIN_VALUE, g, g));
        assertEquals("broken", WalkRejoin.refuse(500, 400, 450, g, g), "the path broke after it was adopted");
        assertNull(WalkRejoin.refuse(500, 400, 399, g, g), "an older break does not count");
        assertEquals("goal", WalkRejoin.refuse(500, 400, Integer.MIN_VALUE, g, new Goal(110, 0, 0, 2)));
    }

    /** ____B____ t 1126–1140 的情形：同一处 14 tick 里 4 次起搜索 → 20 tick 内只有第一次 */
    @Test void throttleSamePlaceForTwentyTicks() {
        Goal cap = new Goal(100, 0, 0, 2);
        assertTrue(WalkRejoin.throttled(cap, 0, 0, 0, 1126, new Goal(101, 0, 0, 2), 3, 0, 2, 1130));
        assertTrue(WalkRejoin.throttled(cap, 0, 0, 0, 1126, cap, 0, 0, 0, 1145));
        assertFalse(WalkRejoin.throttled(cap, 0, 0, 0, 1126, cap, 0, 0, 0, 1146), "20 ticks later");
        assertFalse(WalkRejoin.throttled(cap, 0, 0, 0, 1126, cap, 9, 0, 0, 1130), "started 9 away");
        assertFalse(WalkRejoin.throttled(cap, 0, 0, 0, 1126, new Goal(110, 0, 0, 2), 0, 0, 0, 1130), "another goal");
        assertFalse(WalkRejoin.throttled(null, 0, 0, 0, 1126, cap, 0, 0, 0, 1130));
    }

    @Test void aHalfPathIsUsefulWhenItsEndIsEightCloser() {
        Goal far = new Goal(100, 0, 0, 2);
        assertTrue(WalkRejoin.useful(line(20, false), far), "end 19 closer");
        assertFalse(WalkRejoin.useful(line(6, false), far), "end 5 closer");
        assertFalse(WalkRejoin.useful(line(20, true), far), "complete paths are not half paths");
        assertFalse(WalkRejoin.useful(line(20, false), new Goal(-50, 0, 0, 2)), "leads away");
    }

    @Test void levelOnlyForGoalsNotAboveMaxFall() {
        assertTrue(WalkRejoin.level(new Goal(0, 3, 0, 2), 0, 3));
        assertFalse(WalkRejoin.level(new Goal(0, 4, 0, 2), 0, 3));
    }

    /** 接回：在第 5 步被横推 2.5 格，接前面 8 步里最近的一格，拼上原路其余部分，半截照旧 */
    @Test void rejoinASidePushedHalfPath() {
        Path old = line(40, false);
        int k = PathReuse.nearestAhead(old, 5, WalkRejoin.SPAN, 6.5, 3.0, 0, WalkRejoin.REJOIN_R);
        assertEquals(6, k, "nearest step ahead of the push");
        Path head = new Path(List.of(new Path.Step(6, 0, 2, Moves.Kind.START, null), new Path.Step(6, 0, 1, Moves.Kind.WALK, null),
                new Path.Step(6, 0, 0, Moves.Kind.WALK, null)), true);
        Path joined = PathReuse.splice(head, old, k);
        assertFalse(joined.complete(), "still a half path");
        assertEquals(3 + 40 - 7, joined.size());
        assertEquals(39, joined.last().x());
    }
}
