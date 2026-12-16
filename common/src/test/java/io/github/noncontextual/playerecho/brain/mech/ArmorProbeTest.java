package io.github.noncontextual.playerecho.brain.mech;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-ARMOR-4（11-07 发版后改写）：补位只看编队装备「盔甲」——脱时四格都不补（打完仗也不补），穿时空格照补；装备托管中不补 */
class ArmorProbeTest {
    @Test void armourTopUpFollowsTheSquadEquipRow() {
        assertTrue(ArmorProbe.open(true, false, false), "穿：an empty slot is refilled");
        assertFalse(ArmorProbe.open(false, false, false), "a worn slot is not a gap");
        assertFalse(ArmorProbe.open(true, true, false), "盔甲脱：kept off until the squad is set back to 穿");
        assertFalse(ArmorProbe.open(true, false, true), "equipment escrow");
    }
}
