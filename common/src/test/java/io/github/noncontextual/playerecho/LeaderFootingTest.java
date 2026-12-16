package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.LeaderFooting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** TODO 4zbg：首领着地，或 STILL_TICKS tick 不动，才换竖直上用的高度 */
class LeaderFootingTest {
    private static final String OW = "minecraft:overworld";

    private static double at(LeaderFooting.Track t, long now, double y, boolean ground) {
        return t.y(now, 7, OW, 10.5, y, 20.5, ground);
    }

    private static boolean settled(LeaderFooting.Track t, long now, double y, boolean ground) {
        at(t, now, y, ground);
        return t.settled(now);
    }

    /** N6：着地算站稳；从没站稳过不算 */
    @Test void settledWhenGroundedNotBeforeAnyRecord() {
        var t = new LeaderFooting.Track();
        assertFalse(settled(t, 0, 70.0, false));
        assertTrue(settled(t, 1, 64.0, true));
    }

    /** N6：跳一下（腾空 12 tick）不变成没站稳 */
    @Test void hopStaysSettled() {
        var t = new LeaderFooting.Track();
        settled(t, 0, 64.0, true);
        double[] arc = {64.42, 64.75, 65.0, 65.17, 65.25, 65.24, 65.17, 65.02, 64.82, 64.56, 64.24, 64.0};
        for (int i = 0; i < arc.length; i++) assertTrue(settled(t, 1 + i, arc[i], false), "airborne tick " + i);
        assertTrue(settled(t, 13, 64.0, true));
    }

    /** N6：起飞后 GRACE tick 起算没站稳，悬停不动满 STILL_TICKS 又站稳，高度换成悬停高度 */
    @Test void flightUnsettlesAfterGraceAndHoverSettles() {
        var t = new LeaderFooting.Track();
        settled(t, 0, 64.0, true);
        long now = 1;
        for (double y = 64.25; y <= 74.0; y += 0.25, now++) settled(t, now, y, false);
        assertFalse(t.settled(now - 1), "flying " + (now - 1) + " ticks");
        long hoverFrom = now;
        for (; now < hoverFrom + LeaderFooting.STILL_TICKS - 5; now++) assertFalse(settled(t, now, 74.0, false), "hover tick " + (now - hoverFrom));
        for (int i = 0; i < 10; i++, now++) settled(t, now, 74.0, false);
        assertTrue(t.settled(now - 1));
        assertEquals(74.0, at(t, now, 74.0, false));
    }

    /** N6：沿一条线飞（每 tick 0.216 格）一直没站稳 */
    @Test void movingFlightNeverSettles() {
        var t = new LeaderFooting.Track();
        settled(t, 0, 64.0, true);
        for (int i = 1; i <= 300; i++) {
            boolean s = t.y(i, 7, OW, 10.5 + i * 0.216, 74.0, 20.5, false) > 0 && t.settled(i);
            if (i >= LeaderFooting.GRACE + 10) assertFalse(s, "tick " + i);
        }
    }

    /** N6：悬停站稳之后开始平飞（follow-air 的移动段，0.202 格 / tick）：GRACE tick 后没站稳 */
    @Test void hoverThenMoveUnsettles() {
        var t = new LeaderFooting.Track();
        for (int i = 0; i <= 200; i++) t.y(i, 7, OW, 10.5, 80.75, 20.5, false);
        assertTrue(t.settled(200));
        boolean any = false;
        for (int i = 201; i <= 400; i++) {
            for (int k = 0; k < 3; k++) t.y(i, 7, OW, 10.5 + (i - 200) * 0.202, 80.75, 20.5, false);
            if (i >= 200 + LeaderFooting.GRACE + 5) any |= t.settled(i);
        }
        assertFalse(any);
    }

    /** 11-12 改判：带滑翔物、站在地上的兵（没在飞）按走路的兵算；滑翔中的照实时高度 */
    @Test void gliderCarrierOnTheGroundIsAWalker() {
        assertEquals(80.75, LeaderFooting.followY(false, 92.0, 80.75, true, 69.0, 69.0), "settled leader: settled height, not the live one");
        assertEquals(69.0, LeaderFooting.followY(false, 92.0, 80.75, false, 69.0, 69.0), "unsettled leader: the ground under him");
        assertEquals(92.0, LeaderFooting.followY(true, 92.0, 80.75, false, 69.0, 69.0), "gliding / lifted: live height");
        assertEquals(92.0, LeaderFooting.followY(true, 92.0, 80.75, true, 69.0, 69.0));
    }

    /** N6：首领下面的地面比自己的脚高出 1 格以上（够不着）就按自己的脚高 */
    @Test void unreachableGroundUsesOwnFeet() {
        assertEquals(64.0, LeaderFooting.followY(false, 90.0, 80.0, false, 70.0, 64.0));
        assertEquals(65.0, LeaderFooting.followY(false, 90.0, 80.0, false, 65.0, 64.0));
    }

    @Test void groundedReturnsCurrent() {
        var t = new LeaderFooting.Track();
        assertEquals(64.0, at(t, 0, 64.0, true));
        assertEquals(70.0, at(t, 1, 70.0, true));
    }

    @Test void noRecordReturnsCurrent() {
        assertEquals(66.2, at(new LeaderFooting.Track(), 0, 66.2, false));
    }

    @Test void jumpKeepsGroundY() {
        var t = new LeaderFooting.Track();
        at(t, 0, 64.0, true);
        double[] arc = {64.42, 64.75, 65.0, 65.17, 65.25, 65.24, 65.17, 65.02, 64.82, 64.56, 64.24, 64.0};
        for (int i = 0; i < arc.length; i++) assertEquals(64.0, at(t, 1 + i, arc[i], false), "airborne tick " + i);
        assertEquals(64.0, at(t, 13, 64.0, true));
    }

    @Test void fallOffLedgeKeepsOldYUntilLanding() {
        // 改前 min(实际, 最后站稳)：一离开台边就跟着往下
        var t = new LeaderFooting.Track();
        at(t, 0, 74.0, true);
        double y = 74.0, vy = 0;
        for (int i = 1; y > 64.0; i++) {
            vy = (vy - 0.08) * 0.98;
            y = Math.max(64.0, y + vy);
            assertEquals(74.0, at(t, i, y, false), "falling tick " + i);
        }
        assertEquals(64.0, at(t, 100, 64.0, true));
    }

    @Test void creativeHoverSettlesAfterStillTicks() {
        var t = new LeaderFooting.Track();
        at(t, 0, 64.0, true);
        assertEquals(64.0, at(t, 1, 74.0, false));
        for (int i = 2; i < 1 + LeaderFooting.STILL_TICKS; i++) assertEquals(64.0, at(t, i, 74.0, false), "hover tick " + i);
        assertEquals(74.0, at(t, 1 + LeaderFooting.STILL_TICKS, 74.0, false));
        assertEquals(74.05, at(t, 2 + LeaderFooting.STILL_TICKS, 74.05, false), 1e-9);
    }

    @Test void driftRestartsTheStillWindow() {
        var t = new LeaderFooting.Track();
        at(t, 0, 64.0, true);
        for (int i = 1; i <= 60; i++) at(t, i, 74.0, false);
        // 悬停中漂了 0.5 格：窗口从这一 tick 重新起算
        assertEquals(64.0, t.y(61, 7, OW, 11.0, 74.0, 20.5, false));
        for (int i = 62; i < 61 + LeaderFooting.STILL_TICKS; i++) assertEquals(64.0, t.y(i, 7, OW, 11.0, 74.0, 20.5, false), "tick " + i);
        assertEquals(74.0, t.y(61 + LeaderFooting.STILL_TICKS, 7, OW, 11.0, 74.0, 20.5, false));
    }

    @Test void smallJitterInsideToleranceDoesNotRestart() {
        var t = new LeaderFooting.Track();
        at(t, 0, 64.0, true);
        for (int i = 1; i < 1 + LeaderFooting.STILL_TICKS; i++) assertEquals(64.0, at(t, i, 74.0 + (i % 2 == 0 ? 0.1 : -0.1), false));
        assertEquals(74.1, at(t, 1 + LeaderFooting.STILL_TICKS, 74.1, false), 1e-9);
    }

    @Test void ladderClimbKeepsOldYUntilStillOrGrounded() {
        // 改前爬梯子每 tick 都算站稳
        var t = new LeaderFooting.Track();
        at(t, 0, 64.0, true);
        double y = 64.0;
        for (int i = 1; i <= 50; i++) assertEquals(64.0, at(t, i, y += 0.1176, false), "climbing tick " + i);
        // 最后一格爬上 0.5 格后抓着梯子不动：从这一 tick 起算
        y += 0.5;
        for (int i = 51; i < 51 + LeaderFooting.STILL_TICKS; i++) assertEquals(64.0, at(t, i, y, false), "holding on ladder tick " + i);
        assertEquals(y, at(t, 51 + LeaderFooting.STILL_TICKS, y, false));
        // 另一条路：爬到顶走上台面（着地）马上换
        var u = new LeaderFooting.Track();
        at(u, 0, 64.0, true);
        for (int i = 1; i <= 50; i++) at(u, i, 64.0 + 0.1176 * i, false);
        assertEquals(70.0, at(u, 51, 70.0, true));
    }

    @Test void longFlightNeverFallsBackToLiveY() {
        // 改前记录 600 tick 后改用实时高度：飞 30 秒后兵朝飞行高度垫柱
        var t = new LeaderFooting.Track();
        at(t, 0, 64.0, true);
        for (int i = 1; i <= 2000; i++) assertEquals(64.0, t.y(i, 7, OW, 10.5 + i * 0.5, 90.0, 20.5, false), "flight tick " + i);
    }

    @Test void dimensionOrEntityChangeDropsTheRecord() {
        var t = new LeaderFooting.Track();
        at(t, 0, 64.0, true);
        assertEquals(64.0, at(t, 1, 80.0, false));
        assertEquals(120.0, t.y(2, 7, "minecraft:the_nether", 10.5, 120.0, 20.5, false));
        var u = new LeaderFooting.Track();
        at(u, 0, 64.0, true);
        // 死亡重生 / 重新登录：新的实体 id
        assertEquals(90.0, u.y(1, 8, OW, 10.5, 90.0, 20.5, false));
    }
}
