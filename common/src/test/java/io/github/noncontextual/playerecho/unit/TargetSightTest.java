package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.perception.Seen;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TargetSightTest {
    @Test
    void bodyAndLabelAreScopedToOneIdAndOneTick() {
        var sight = new TargetLayer.Sight();
        sight.bodies.put(7, true);
        sight.labels.add(8);
        sight.bodies.put(9, false);
        assertTrue(sight.body(7));
        assertTrue(sight.visual(8));
        assertFalse(sight.body(8));
        assertFalse(sight.visual(9));
        assertFalse(sight.visual(10));
        sight.clear();
        assertFalse(sight.visual(7));
        assertFalse(sight.visual(8));
    }

    @Test
    void rememberedAltitudeAndGroundFlagCannotSwitchCamera() {
        var enemy = new Snapshot.EnemyView();
        enemy.remembered = true;
        enemy.dy = 30;
        assertFalse(Seen.Camera.aerial(enemy, true));
        enemy.visible = true;
        assertTrue(Seen.Camera.aerial(enemy, false));
        enemy.dy = 0;
        assertTrue(Seen.Camera.aerial(enemy, true));
        enemy.onGround = true;
        assertFalse(Seen.Camera.aerial(enemy, true));
    }
}
