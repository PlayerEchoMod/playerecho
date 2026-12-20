package io.github.noncontextual.playerecho.brain.skill.mace;

import org.junit.jupiter.api.Test;

import static io.github.noncontextual.playerecho.brain.skill.mace.FlightTable.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FlightTableTest {
    private static Move at(double above, double apex, double vy, Body b, boolean lands, boolean rocket) {
        return move(where(above, apex, vy, 13, rocket), b, vy, lands, rocket);
    }

    /** 一趟完整的两段：爬升、换胸甲停住、换回鞘翅展开、俯冲、到头顶再换胸甲砸 */
    @Test
    void oneFlightGoesChestWingsChest() {
        assertEquals(Move.CLIMB, at(0, 3, 0.8, Body.GLIDING, false, true));
        assertEquals(Move.STALL, at(6, 14, 1.2, Body.GLIDING, false, true));
        assertEquals(Move.WAIT, at(9, 14, 0.7, Body.CHEST, false, true));
        assertEquals(Move.WINGS, at(13, 13.5, 0, Body.CHEST, false, true));
        assertEquals(Move.OPEN, at(13, 13, -0.1, Body.WINGS, false, true));
        assertEquals(Move.DIVE, at(12, 12, -0.8, Body.GLIDING, false, true));
        assertEquals(Move.SWAP, at(6, 6, -1.5, Body.GLIDING, true, true));
        assertEquals(Move.STRIKE, at(4, 4, -1.6, Body.CHEST, true, true));
    }

    @Test
    void climbsAgainWhenHeIsLevelOrAbove() {
        assertEquals(Move.CLIMB, at(1, 1, -0.5, Body.GLIDING, false, true));
        assertEquals(Move.CLIMB, at(-6, -6, -0.5, Body.GLIDING, false, true));
        assertEquals(Move.WINGS, at(-6, -6, -0.5, Body.CHEST, false, true));
        assertEquals(Move.DIVE, at(1, 1, -0.5, Body.GLIDING, false, false));
    }
}
