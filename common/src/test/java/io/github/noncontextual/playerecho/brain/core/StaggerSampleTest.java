package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** [cmd] 采样（research/idle_ring_1107 §4-1）：每兵每 20 tick 正好一行，且落在这名兵的 LOD 决策 tick 上（Brain.skip：(tick + phase mod 4) &amp; 3 == 0） */
class StaggerSampleTest {
    @Test
    void everySoldierIsSampledOncePerTwentyTicksOnItsOwnDecisionTick() {
        for (int phase = 0; phase < Stagger.SPAN; phase++) {
            int hits = 0;
            for (long tick = 1000; tick < 1020; tick++) {
                if (!Stagger.sampled(tick, phase, 20)) continue;
                hits++;
                assertEquals(0, (tick + Math.floorMod(phase, 4)) & 3, "phase " + phase + " sampled at " + tick + ", not a LOD decision tick");
            }
            assertEquals(1, hits, "phase " + phase);
        }
    }

    @Test
    void negativeArgumentsStillSampleOncePerPeriod() {
        int hits = 0;
        for (long tick = -40; tick < -20; tick++) if (Stagger.sampled(tick, -7, 20)) hits++;
        assertEquals(1, hits);
    }
}
