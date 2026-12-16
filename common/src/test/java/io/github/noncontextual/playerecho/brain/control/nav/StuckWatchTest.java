package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 卡住兜底的计时（D，11-08）：每兵延迟（钉 60 tick）内没有进展才触发；走开 2 格 / 近 1.5 格重新计时；不在赶路就清掉 */
class StuckWatchTest {
    @Test
    void firesAfterTheDelayWithoutProgress() {
        StuckWatch w = new StuckWatch(60);
        for (int t = 0; t < 60; t++) assertFalse(w.tick(0.5 + 0.01 * (t % 3), 0.5, 7, true, t), "tick " + t);
        assertTrue(w.tick(0.5, 0.5, 7, true, 60));
    }

    @Test
    void movingOrClosingInRestarts() {
        StuckWatch w = new StuckWatch(60);
        w.tick(0, 0, 10, true, 0);
        assertFalse(w.tick(2.1, 0, 10, true, 50), "walked 2 blocks: re-anchored");
        assertFalse(w.tick(2.1, 0, 10, true, 100));
        assertTrue(w.tick(2.1, 0, 10, true, 110));
        w.tick(0, 0, 10, true, 200);
        assertFalse(w.tick(0.5, 0, 8.4, true, 250), "1.6 closer: re-anchored");
        assertFalse(w.tick(0.5, 0, 8.4, true, 300));
    }

    @Test
    void inactiveClearsAndRearmShortensTheNextWait() {
        StuckWatch w = new StuckWatch(80);
        w.tick(0, 0, 10, true, 0);
        assertFalse(w.tick(0, 0, 10, false, 79));
        assertFalse(w.tick(0, 0, 10, true, 80), "inactive tick cleared the anchor");
        assertFalse(w.tick(0, 0, 10, true, 159));
        assertTrue(w.tick(0, 0, 10, true, 160));
        // 挖开一步走进去以后只等 20 tick
        w.rearm(1, 0, 9, 200, 20);
        assertFalse(w.tick(1, 0, 9, true, 219));
        assertTrue(w.tick(1, 0, 9, true, 220));
    }
}
