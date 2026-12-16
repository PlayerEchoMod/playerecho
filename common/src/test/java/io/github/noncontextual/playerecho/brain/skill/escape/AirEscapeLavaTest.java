package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** 避险鞘翅脚下是岩浆时不压坡降落（飞进岩浆修复） */
class AirEscapeLavaTest {
    private static AirEscapeUtility.Directive far(boolean lavaBelow) {
        Snapshot s = new Snapshot();
        s.self.pos = new Vec3(40, 90, 0);
        s.self.hp = 20;
        s.buff.lavaBelow = lavaBelow;
        return AirEscapeUtility.evaluate(s, new Vec3(0, 64, 0), 0, 1, 60, false, false, false, false, false, false, 1);
    }

    @Test
    void spiralLandsOverGroundButNotOverLava() {
        assertEquals(AirEscapeUtility.Maneuver.SPIRAL_LAND, far(false).mode(), "far, high, unpressured → land");
        assertNotEquals(AirEscapeUtility.Maneuver.SPIRAL_LAND, far(true).mode(), "lava below → keep flying");
    }
}
