package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 11-20 AI 助手裁决：原地起飞只认推进烟花（#flightFirework），带星的烟花不算（原来按物品 id 认） */
class DescendTakeoffTest {
    @Test
    void starFireworkDoesNotCount() {
        Snapshot s = new Snapshot();
        s.self.onGround = true;
        s.descend.takeoffClear = true;
        s.inv.slots.put("minecraft:firework_rocket", 7);
        assertTrue(s.inv.slotOf("minecraft:firework_rocket") >= 0, "before: the id alone made takeoff ready");
        assertFalse(Descend.takeoffReady(s), "after: a star firework is not a flight rocket");
        s.inv.slots.put(ItemIds.FLIGHT_ROCKET, 7);
        assertTrue(Descend.takeoffReady(s));
    }

    /** replay_fix_1121 A3 */
    @Test
    void noHeadroomNoTakeoff() {
        Snapshot s = new Snapshot();
        s.self.onGround = true;
        s.inv.slots.put(ItemIds.FLIGHT_ROCKET, 7);
        s.descend.takeoffClear = false;
        assertFalse(Descend.takeoffReady(s));
    }
}
