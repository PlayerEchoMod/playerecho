package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 实现审计 #1：命令坐标在解析时拒绝 NaN / 无穷 / 出界；画路线的连线点数有上限 */
class LeaderCoordsTest {
    @Test
    void rejectsBadCoordinates() {
        assertTrue(LeaderDispatcher.validCoord(0, 64, 0, -64, 319));
        assertTrue(LeaderDispatcher.validCoord(-3.0E7, -64, 3.0E7, -64, 319));
        assertTrue(LeaderDispatcher.validCoord(0, 320, 0, -64, 319));
        assertFalse(LeaderDispatcher.validCoord(Double.NaN, 64, 0, -64, 319));
        assertFalse(LeaderDispatcher.validCoord(0, Double.NaN, 0, -64, 319));
        assertFalse(LeaderDispatcher.validCoord(0, 64, Double.POSITIVE_INFINITY, -64, 319));
        assertFalse(LeaderDispatcher.validCoord(1e308, 64, 0, -64, 319));
        assertFalse(LeaderDispatcher.validCoord(0, 64, -3.0E7 - 1, -64, 319));
        assertFalse(LeaderDispatcher.validCoord(0, -65, 0, -64, 319));
        assertFalse(LeaderDispatcher.validCoord(0, 99999, 0, -64, 319));
    }

    @Test
    void particleStepsCapped() {
        assertEquals(2, LeaderClick.dotStep(40));
        for (double len : new double[]{1e3, 1e6, 6e7, Double.MAX_VALUE}) assertTrue(len / LeaderClick.dotStep(len) <= LeaderClick.MAX_LEG_DOTS + 1e-9, "len " + len);
        assertTrue(Double.isInfinite(LeaderClick.dotStep(Double.POSITIVE_INFINITY)));
        assertTrue(Double.isInfinite(LeaderClick.dotStep(Double.NaN)));
    }
}
