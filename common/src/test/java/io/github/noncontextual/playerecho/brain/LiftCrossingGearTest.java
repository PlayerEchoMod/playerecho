package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.PearlLanding;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LiftCrossingGearTest {
    @Test void hotbarPearlIsFollowGearOnlyForAnObservedCrossing() {
        var s = new Snapshot();
        var gear = SkillClaims.Item.LIFT_GEAR.has;
        s.inv.slots.put(ItemIds.PEARL, 4);
        assertFalse(gear.test(s));

        s.lift.crossing = new PearlLanding(1, "minecraft:overworld", new Vec3(14, 64, 0), .8, .6);
        assertTrue(gear.test(s));
        s.inv.slots.clear();
        s.inv.packSlots.put(ItemIds.PEARL, 13);
        assertFalse(gear.test(s));
    }
}
