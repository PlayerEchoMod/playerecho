package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.style.FlightCourse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 追兵贴在身后：俯冲攒速度甩开他，脚下是岩浆时不往下冲（飞进岩浆修复） */
class AirEscapeLavaTest {
    private static AirEscapeUtility.Directive chased(boolean lavaBelow) {
        Snapshot s = new Snapshot();
        s.self.pos = new Vec3(40, 90, 0);
        s.self.eye = new Vec3(40, 90.4, 0);
        s.self.vel = new Vec3(0, -0.1, 0.4);
        s.self.gliding = true;
        s.self.hp = 8;
        s.buff.lavaBelow = lavaBelow;
        s.lift.flightTurnTicks = angle -> 1 + angle / 25;
        var foe = new Snapshot.EnemyView();
        foe.visible = foe.gliding = true;
        foe.mainHandClass = "sword";
        foe.pos = new Vec3(40, 91, -4);
        foe.eye = new Vec3(40, 91.4, -4);
        foe.estVel = new Vec3(0, -0.1, 0.5);
        foe.dist = 4.1;
        foe.facingDot = 1;
        s.targets.add(foe);
        return AirEscapeUtility.evaluate(s, 0, AirEscapeUtility.SOAR, FlightCourse.COAST, null, () -> null);
    }

    @Test
    void divesForSpeedOverGroundButNotOverLava() {
        assertTrue(chased(false).pitch() > AirEscapeUtility.SOAR, "over ground the dive outruns him");
        assertTrue(chased(true).pitch() <= AirEscapeUtility.SOAR, "lava below: no dive");
    }
}
