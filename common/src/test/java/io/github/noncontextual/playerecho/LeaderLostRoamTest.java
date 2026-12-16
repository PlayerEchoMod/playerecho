package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.brain.core.FollowCombatScope;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 首领去了别的维度、兵没有门可走：按自由活动打，不站桩（leaderless_roam_1210 续） */
class LeaderLostRoamTest {
    @Test
    void leaderInOtherWorldWithoutGateRoams() {
        assertTrue(LeaderArmy.leaderLost(true, false, false), "leader elsewhere, no gate leg / ride → roam");
        assertFalse(LeaderArmy.leaderLost(true, false, true), "a gate to follow keeps the soldier following through it");
        assertFalse(LeaderArmy.leaderLost(true, true, false), "same world → follow as usual");
        assertTrue(LeaderArmy.leaderLost(false, true, false), "offline leader → roam (unchanged)");
    }

    @Test
    void absentLeaderScopeFreesTargetingAndRecoversWhenTheLeaderComesBack() {
        FollowCombatScope scope = new FollowCombatScope();
        Object task = new Object();
        UUID lead = UUID.randomUUID(), enemy = UUID.randomUUID();
        Vec3 self = new Vec3(0, 64, 0), far = new Vec3(200, 64, 0);
        scope.update(task, lead, "minecraft:overworld", true, self, self, 64, null, 3, 0, 200);
        // 首领进了下界：本维度看不到活首领
        for (long t = 1; t <= 200; t++) scope.update(task, lead, "minecraft:overworld", true, self, null, 0, null, 3, t, 200);
        assertTrue(scope.defendOnly(enemy), "before follow.absentFree: defend only");
        scope.update(task, lead, "minecraft:overworld", true, self, null, 0, null, 3, 201, 200);
        assertTrue(scope.released(), "absent past follow.absentFree → free");
        assertFalse(scope.defendOnly(enemy), "free soldiers pick fights like free roam");
        assertTrue(scope.allowed(enemy, far, false), "targets outside the old circle are allowed");
        scope.update(task, lead, "minecraft:overworld", true, self, self, 64, null, 3, 202, 200);
        assertFalse(scope.released(), "leader back in this world → follow again at once");
    }
}
