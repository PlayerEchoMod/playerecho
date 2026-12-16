package io.github.noncontextual.playerecho.brain.perception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** ATTN1211：缺帧时延迟视图给更早的旧帧，不给最新帧 */
class WorldTapeGapTest {
    @Test
    void aMissingFrameFallsBackToTheLastOlderOne() {
        var t = new WorldTape.Track();
        t.put(100, 1, 0, 0);
        t.put(101, 2, 0, 0);
        t.put(105, 9, 0, 0);
        assertEquals(2, t.frame(103).x);
        assertEquals(9, t.frame(105).x);
    }
}
