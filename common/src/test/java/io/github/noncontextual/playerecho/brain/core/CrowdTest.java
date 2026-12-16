package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 按人数放大的半径（作者 11-13）：小队不变，人多了才放大；人数变一两个不跳 */
class CrowdTest {
    @Test void smallArmiesKeepTheCurrentRadii() {
        for (int n = 0; n <= Crowd.REF; n++) assertEquals(1.0, Crowd.scale(n), 1e-9, "n=" + n);
        for (int n = 0; n <= 40; n++) assertEquals(Crowd.PLATFORM_MIN, Crowd.platformRadius(n), "n=" + n);
    }

    @Test void scaleGrowsWithTheSquareRootOfTheHeadCountInSteps() {
        assertEquals(Math.sqrt(40 / 30.0), Crowd.scale(31), 1e-9);
        assertEquals(Crowd.scale(31), Crowd.scale(40), 1e-9, "same step, same scale");
        assertEquals(Math.sqrt(100 / 30.0), Crowd.scale(100), 1e-9);
        assertTrue(Crowd.scale(41) > Crowd.scale(40));
    }

    @Test void platformHasAColumnForEverySoldierUpToTheCap() {
        for (int n = 1; n <= 220; n++) {
            int r = Crowd.platformRadius(n);
            assertTrue(2 * r * (r + 1) >= n, "n=" + n + " r=" + r);
            assertTrue(r == Crowd.PLATFORM_MIN || 2 * (r - 1) * r < n, "smallest ring count that fits, n=" + n);
        }
        assertEquals(6, Crowd.platformRadius(80));
        assertEquals(7, Crowd.platformRadius(100));
        assertEquals(Crowd.PLATFORM_MAX, Crowd.platformRadius(1000));
    }
}
