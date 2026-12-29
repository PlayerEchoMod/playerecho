package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 残血弹起后滑走还是扔珍珠：人、习惯、背包、敌人都一样，只差四面有没有墙 */
class AirEscapeChooseTest {
    private static Snapshot risen() {
        Snapshot s = SoldierPearlEscapeTest.snap();
        s.need = Need.AVOID;
        s.self.hp = 14;
        s.self.maxHp = 20;
        s.self.onGround = false;
        s.self.pos = new Vec3(0, 70, 0);
        s.self.eye = new Vec3(0, 71.62, 0);
        s.self.yaw = 90;
        s.target().dist = 6.7;
        s.mace.elytraUsable = true;
        s.mace.elytraHotbar = 3;
        s.mace.firework = 4;
        s.inv.counts.put(ItemIds.ROCKET, 32);
        s.inv.counts.put(ItemIds.PEARL, 8);
        return s;
    }

    private static AirEscape.Method choose(Snapshot s, double glideTier, double pearlTier) {
        var habit = SoldierPearlEscapeTest.habit(Map.of("airEscape.glide", 0.6, "airEscape.pearl", 0.4, "airEat.glide", 0.8,
                "tier.glide", glideTier, "tier.pearlThrow", pearlTier));
        return AirEscape.flight(null).choose(new SkillContext(s, null, null, habit, null, Rng.seeded(3)));
    }

    @Test
    void wallsTurnAGlideIntoAPearl() {
        Snapshot open = risen(), pit = risen();
        pit.descend.walls = new double[8];
        Arrays.fill(pit.descend.walls, 1);
        assertEquals(AirEscape.Method.GLIDE, choose(open, 2, 3), "a better pearl hand does not outrank the cheaper way out");
        assertEquals(AirEscape.Method.PEARL, choose(pit, 2, 2), "the rocket would drive him into the wall");
        assertEquals(AirEscape.Method.GLIDE, choose(pit, 2, 0), "cannot throw: the wall is still better than nothing");
        assertEquals(AirEscape.Method.NONE, choose(open, 0, 0));
    }
}
