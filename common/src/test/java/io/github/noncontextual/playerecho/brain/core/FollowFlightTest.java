package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 跟随起飞的交战前提（C7 / S3-3）；起飞还是走路的抽签见 FlightDrawTest */
class FollowFlightTest {
    private static final FollowFlight.Params K = new FollowFlight.Params(32);

    @Test
    void onlyVisibleTargetsInsideEngageRadiusBlockTakeoff() {
        assertFalse(FollowFlight.engaged(K, List.of()));
        assertFalse(FollowFlight.engaged(K, List.of(enemy(false, 5))), "a remembered / hidden target does not hold the flyer on the ground");
        assertFalse(FollowFlight.engaged(K, List.of(enemy(true, 40))), "a visible target outside the engage radius does not either");
        assertTrue(FollowFlight.engaged(K, List.of(enemy(true, 40), enemy(true, 20))), "any visible target inside the radius does");
    }

    @Test
    void paramsComeFromMaceSkillJson() {
        FollowFlight.Params p = ContentRegistry.followFlight();
        assertTrue(p.engageRadius() > 0);
    }

    private static Snapshot.EnemyView enemy(boolean visible, double dist) {
        Snapshot.EnemyView v = new Snapshot.EnemyView();
        v.visible = visible;
        v.dist = dist;
        return v;
    }
}
