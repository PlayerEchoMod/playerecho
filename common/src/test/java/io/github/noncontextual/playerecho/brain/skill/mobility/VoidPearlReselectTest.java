package io.github.noncontextual.playerecho.brain.skill.mobility;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VoidPearlReselectTest {
    @Test
    void lostTicksCountUpAndResetOnSolution() {
        int lost = 0;
        for (int i = 0; i < Descend.PEARL_LOST - 1; i++) lost = Descend.pearlLostTicks(lost, false);
        assertEquals(Descend.PEARL_LOST - 1, lost);
        assertFalse(Descend.pearlReselect(lost, 0));
        assertEquals(0, Descend.pearlLostTicks(lost, true));
        lost = Descend.pearlLostTicks(lost, false);
        assertEquals(Descend.PEARL_LOST, lost);
        assertTrue(Descend.pearlReselect(lost, 0));
    }

    @Test
    void atMostTwoReselectsPerFall() {
        assertTrue(Descend.pearlReselect(Descend.PEARL_LOST, 1));
        assertFalse(Descend.pearlReselect(Descend.PEARL_LOST, 2));
        assertFalse(Descend.pearlReselect(Descend.PEARL_LOST + 50, 3));
    }
}
