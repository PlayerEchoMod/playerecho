package io.github.noncontextual.playerecho.brain.skill.mace;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** AC-FIX-C6b：航线地面起飞的第一发烟花不受巡航距离门（11-06 ac_flight_supply_mixed 形状 A） */
class FollowLiftRouteRocketTest {
    /** 全集红的实况：起跳 x 6.57，落点 70.5，63.9 格；三级烟花巡航门 64；爬升点高出 4.7 格 */
    @Test void groundTakeoffClimbFiresBelowTheCruiseGate() {
        assertTrue(FollowLift.routeRocket(true, 0, true, 63.9, 3, .4, false));
        // 改前的式子：同一局面不放
        assertFalse(63.9 > 28 + 3 * 12);
    }
    @Test void laterLegClimbNearTheGoalStillObeysTheGate() {
        assertFalse(FollowLift.routeRocket(true, 1, true, 30, 3, .4, false));
        assertTrue(FollowLift.routeRocket(true, 1, true, 70, 3, .4, false));
    }
    @Test void cruiseBoostNeedsDistanceSlownessAndNoSurplus() {
        assertTrue(FollowLift.routeRocket(true, 1, false, 70, 3, 1.0, false));
        assertFalse(FollowLift.routeRocket(true, 1, false, 60, 3, 1.0, false));
        assertFalse(FollowLift.routeRocket(true, 1, false, 70, 3, 1.2, false));
        assertFalse(FollowLift.routeRocket(true, 1, false, 70, 3, 1.0, true));
        // 第一腿已到巡航高度（不再要爬）也回到巡航规则
        assertFalse(FollowLift.routeRocket(true, 0, false, 63.9, 3, .4, false));
        assertTrue(FollowLift.routeRocket(true, 0, false, 41, 1, .4, false));
    }
    @Test void neverWithoutAlignment() {
        assertFalse(FollowLift.routeRocket(false, 0, true, 63.9, 3, .4, false));
        assertFalse(FollowLift.routeRocket(false, 1, false, 90, 1, .4, false));
    }
}
