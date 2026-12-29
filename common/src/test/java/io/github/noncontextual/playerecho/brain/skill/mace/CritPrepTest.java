package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.MaceView;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-CRIT-3：档 3 出锤前满足暴击的蓄力条件；档 0–2 不变 */
class CritPrepTest {
    @Test
    void tier3SwapsToTheSourceWeaponOnTheFirstAirTick() {
        assertEquals(0, AirStrike.firstSwap(3, 4));
        for (int t = 0; t <= 2; t++) assertEquals(4, AirStrike.firstSwap(t, 4));
    }

    @Test
    void tier3NeverFallsHoldingTheMaceWhenASourceWeaponExists() {
        MaceView m = new MaceView();
        m.mace = 0;
        m.axe = 1;
        m.spear = 4;
        m.sword = 5;
        assertEquals(5, AirStrike.perfectHold(-1, m, 3, 3, false), "sword charges fastest");
        m.sword = -1;
        assertEquals(1, AirStrike.perfectHold(-1, m, 3, 3, false));
        m.axe = -1;
        assertEquals(4, AirStrike.perfectHold(-1, m, 3, 3, false));
        assertEquals(-1, AirStrike.perfectHold(-1, m, 3, 1, false), "quickSwap < 2: swap and click are different ticks, the mace's own charge is read");
        assertEquals(-1, AirStrike.perfectHold(-1, m, 2, 3, false), "tier 2 keeps the drawn mace");
        assertEquals(-1, AirStrike.perfectHold(-1, m, 3, 3, true), "after elytra armor swap with no elytra in the hotbar: mace");
        m.elytraHotbar = 7;
        assertEquals(7, AirStrike.perfectHold(-1, m, 3, 3, true), "after elytra armor swap: hold the swapped-off elytra (non-weapon, 5-tick charge)");
        assertEquals(-1, AirStrike.perfectHold(-1, m, 2, 3, true));
        assertEquals(4, AirStrike.perfectHold(4, m, 3, 3, false), "a drawn source weapon is kept");
    }
}
