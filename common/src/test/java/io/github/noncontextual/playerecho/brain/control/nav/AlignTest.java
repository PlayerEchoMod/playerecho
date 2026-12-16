package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AlignTest {
    @Test
    void withinToleranceIsAligned() {
        assertTrue(PathFollow.aligned(10, 0, 15));
        assertTrue(PathFollow.aligned(-15, 0, 15));
        assertFalse(PathFollow.aligned(16, 0, 15));
        assertFalse(PathFollow.aligned(80, 0, 15));
    }

    @Test
    void wrapsAcrossPlusMinus180() {
        assertTrue(PathFollow.aligned(175, -175, 15));
        assertTrue(PathFollow.aligned(-170, 179, 15));
        assertFalse(PathFollow.aligned(160, -170, 15));
        assertTrue(PathFollow.aligned(725, 0, 5));
        assertTrue(PathFollow.aligned(-350, 5, 15));
    }
}
