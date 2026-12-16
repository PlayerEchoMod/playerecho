package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StyleWeaponTest {
    @Test
    void keepLoadedCrossbowDuringPursuitUntilMeleeReach() {
        var s = new Snapshot();
        var c = new SkillContext(s, null, null, null, null, null);
        s.self.mainHandClass = "crossbow";
        s.host.shooterTicks = 0;
        assertFalse(StyleWeapon.held(c));
        var target = new Snapshot.EnemyView();
        s.targets.add(target);
        assertTrue(StyleWeapon.held(c));
        target.inReach = true;
        assertFalse(StyleWeapon.held(c));
        target.inReach = false;
        s.host.shooterTicks = 1;
        assertFalse(StyleWeapon.held(c));
    }
}
