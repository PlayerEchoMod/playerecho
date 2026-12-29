package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PvpTargetPriorityTest {

    @Test
    void focusPenaltySpreadsEqualTargetsWithoutBlockingLastTarget() {
        int[] assignments = new int[6];
        for (int soldier = 0; soldier < 5; soldier++) {
            int best = 0;
            for (int enemy = 1; enemy < assignments.length; enemy++) {
                if (PvpTargetPriority.score(2, true, 0, assignments[enemy])
                        > PvpTargetPriority.score(2, true, 0, assignments[best])) best = enemy;
            }
            assignments[best]++;
        }
        assertEquals(Arrays.toString(new int[] {1, 1, 1, 1, 1, 0}), Arrays.toString(assignments));
    }

    @Test
    void recentHitBonusExpires() {
        assertTrue(PvpTargetPriority.hitBonus(5) > PvpTargetPriority.hitBonus(21));
        assertEquals(0.0, PvpTargetPriority.hitBonus(40));
    }
}
