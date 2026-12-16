package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.GateAccess.Entrant;
import io.github.noncontextual.playerecho.brain.control.route.GateAccess.Outcome;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** gate_network_1210 §12.1 #3、#5：全服门网按进门者的权限与欲望分流 */
class GateAccessTest {
    @Test
    void networkOffIsAPlainNetherPortal() {
        for (Entrant who : Entrant.values()) assertEquals(Outcome.PASS, GateAccess.decide(false, 10, who, true), who + "：关了网络 = 原版去下界");
    }

    @Test
    void noOtherNetworkGateMeansNoReachableGate() {
        for (Entrant who : Entrant.values()) assertEquals(Outcome.BLOCKED, GateAccess.decide(true, 0, who, true), who + "：全服除入口外没有门");
    }

    @Test
    void gateSkilledBotsPickByTheirOwnGoalOtherwiseRandom() {
        assertEquals(Outcome.GOAL, GateAccess.decide(true, 5, Entrant.GATE_BOT, true), "有 NETHER_GATE 的 Bot 按自己此刻的目标点");
        assertEquals(Outcome.RANDOM, GateAccess.decide(true, 5, Entrant.GATE_BOT, false), "没有目标点的挤进去也随机");
    }

    @Test
    void botsWithoutGateTechNeverPlanAndAreScatteredRandomly() {
        assertFalse(GateAccess.plans(Entrant.BOT), "无 NETHER_GATE：offers 为空，不主动用门");
        assertEquals(Outcome.RANDOM, GateAccess.decide(true, 5, Entrant.BOT, true), "被击退进门：随机，即使它有目标");
        assertTrue(GateAccess.plans(Entrant.GATE_BOT), "有 NETHER_GATE：全服网络门纳入选路（跨阵营借门）");
        assertFalse(GateAccess.plans(Entrant.LEADER));
        assertFalse(GateAccess.plans(Entrant.OTHER));
    }

    @Test
    void humanLeaderFollowsPersonalDestinationElseRandom() {
        assertEquals(Outcome.GOAL, GateAccess.decide(true, 3, Entrant.LEADER, true), "设了个人目的地：按效用分散");
        assertEquals(Outcome.RANDOM, GateAccess.decide(true, 3, Entrant.LEADER, false), "没设：随机");
    }

    @Test
    void strangersAndMobsAreTeleportedRandomly() {
        assertEquals(Outcome.RANDOM, GateAccess.decide(true, 3, Entrant.OTHER, false));
        assertEquals(Outcome.RANDOM, GateAccess.decide(true, 3, Entrant.OTHER, true), "陌生玩家 / 生物没有欲望可言");
    }

    @Test
    void randomIndexStaysInRange() {
        assertEquals(0, GateAccess.random(4, 0));
        assertEquals(3, GateAccess.random(4, 0.999999));
        assertEquals(2, GateAccess.random(4, 0.5));
        assertEquals(0, GateAccess.random(1, 0.7));
    }
}
