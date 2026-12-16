package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DragonWaitTest {
    private Snapshot high() {
        Snapshot s = new Snapshot();
        s.self.onGround = true;
        s.self.eye = new Vec3(0, 1.62, 0);
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.dragon = e.visible = true;
        e.pos = new Vec3(0, 80, 0);
        s.targets.add(e);
        return s;
    }

    @Test void observedHeightControlsWaitWithoutReadingPhase() {
        Snapshot s = high();
        assertTrue(DragonWait.wanted(s));
        s.target().pos = new Vec3(0, 1.62 + 3 + 1.2522, 0);
        assertFalse(DragonWait.wanted(s));
        s.target().pos = s.target().pos.add(new Vec3(0, 0.001, 0));
        assertTrue(DragonWait.wanted(s));
        s.target().visible = false;
        assertFalse(DragonWait.wanted(s));
        s.target().visible = true;
        s.target().dragon = false;
        assertFalse(DragonWait.wanted(s));
        s.targets.clear();
        assertFalse(DragonWait.wanted(s));
    }

    @Test void waitDoesNotClaimAirborneOrRecoveryOrReachableWindows() {
        Snapshot s = high();
        s.self.onGround = false;
        assertFalse(DragonWait.wanted(s));
        s.self.onGround = true;
        s.self.hurtTime = 10;
        assertFalse(DragonWait.wanted(s));
        s.self.hurtTime = 0;
        s.self.inWater = true;
        assertFalse(DragonWait.wanted(s));
        s.self.inWater = false;
        s.target().inReach = true;
        assertFalse(DragonWait.wanted(s));
        s.target().inReach = false;
        s.mace.spearCrosshair = true;
        assertFalse(DragonWait.wanted(s));
    }
}
