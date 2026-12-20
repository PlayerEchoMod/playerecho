package io.github.noncontextual.playerecho.input;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TODO 4zbh G2：让位放行（EdgeYield.yieldReleases）照 InputTick.head 的用法逐 tick 驱动。
 * ①AC-BRIDGE-6 的互等（不是跳坑的兵一直被要求让位）照旧在 YIELD_MAX + 1 tick 放行；②地面上计划跳坑的兵对方一直在搭就一直让，不放行；
 * ③对方停止搭路后让位条件不再成立，跳坑兵马上走；跳坑步结束（路改成平走）后积着的计数下一 tick 放行
 */
class YieldReleaseTest {
    /** InputTick.head 让位那一段的计数（yielding 为真时） */
    private static final class Clock {
        int run;
        long restUntil = Long.MIN_VALUE / 2;

        /** 返回这一 tick 让不让 */
        boolean tick(long now, boolean wants, boolean groundedLeap) {
            boolean yielding = now >= restUntil && wants;
            if (yielding) {
                if (EdgeYield.yieldReleases(++run, groundedLeap)) {
                    restUntil = now + BotInput.YIELD_REST;
                    run = 0;
                } else if (groundedLeap) run = Math.min(run, BotInput.YIELD_MAX + 1);
            } else run = 0;
            return yielding;
        }
    }

    @Test
    void pillarDeadlockStillReleases() {
        Clock c = new Clock();
        int firstFree = -1;
        for (int t = 0; t < 200 && firstFree < 0; t++) if (!c.tick(t, true, false)) firstFree = t;
        assertEquals(BotInput.YIELD_MAX + 1, firstFree);
        // 放行 YIELD_REST tick 后又开始让
        for (int t = firstFree; t < firstFree + BotInput.YIELD_REST - 1; t++) assertFalse(c.tick(t, true, false));
        assertTrue(c.tick(firstFree + BotInput.YIELD_REST - 1, true, false));
    }

    @Test
    void groundedLeapKeepsYieldingWhileTheBuilderBuilds() {
        Clock c = new Clock();
        for (int t = 0; t < 1000; t++) assertTrue(c.tick(t, true, true), "tick " + t);
        // 对方搭完（让位条件不成立）：这一 tick 就不让
        assertFalse(c.tick(1000, false, true));
    }

    @Test
    void leapStepEndingReleasesTheHeldCount() {
        Clock c = new Clock();
        for (int t = 0; t < 100; t++) c.tick(t, true, true);
        // 路改成平走（不是跳坑了）、对方还在搭：按原规则放行
        assertTrue(c.tick(100, true, false));
        assertFalse(c.tick(101, true, false));
    }
}
