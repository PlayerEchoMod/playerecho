package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.control.nav.JumpSim;
import io.github.noncontextual.playerecho.brain.control.nav.SprintJump;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** O11 M6 起跳模拟（Baritone 1.21.4 SprintJump 的做法：三档速度都落在要去的格上才跳）；推演本身是 MoveGuard.simulate */
class JumpSimTest {
    private static final MoveGuard.Keys RUN_JUMP = new MoveGuard.Keys(1, 0, true, true, false);

    /** 着地疾跑稳态（SprintJump.RUN_V，朝 yaw 方向） */
    private static MoveGuard.Body running(double x, double y, double z, float yaw) {
        double r = Math.toRadians(yaw);
        return new MoveGuard.Body(x, y, z, -Math.sin(r) * SprintJump.RUN_V, -0.0784, Math.cos(r) * SprintJump.RUN_V, true, 0, yaw, true);
    }

    /** 3 宽台阶往 +z 上（x −1..1；第 i 级在 z = 2 + i、顶高 i + 1），地面顶高 0 */
    private static MoveGuardTest.Grid stairs() {
        MoveGuardTest.Grid g = new MoveGuardTest.Grid().fill(-8, -1, -8, 8, -1, 16);
        g.bottom = -64;
        for (int i = 0; i < 6; i++) for (int x = -1; x <= 1; x++) for (int y = 0; y <= i; y++) g.block(x, y, 2 + i);
        return g;
    }

    /** 平地上的疾跑跳：中间那一档的落点距离 = SprintJump.STEADY（同一套原版运动学，两份实现互相核） */
    @Test
    void flatSprintJumpLandsWhereTheVanillaFormulaSays() {
        MoveGuardTest.Grid g = new MoveGuardTest.Grid().fill(-8, -1, -8, 8, -1, 16);
        MoveGuard.Body b = running(0.5, 0, 0.5, 0);
        JumpSim.Verdict v = JumpSim.check(g, b, RUN_JUMP, 0, 0, 4);
        assertTrue(v.ok(), v.toString());
        MoveGuard.Outcome mid = MoveGuard.simulate(g, b, RUN_JUMP, true, 3);
        assertEquals(SprintJump.STEADY, mid.end().z() - b.z(), 0.05, mid.toString());
        assertEquals(12, mid.ticks(), "flat jump airtime = Primitives.JUMP");
        MoveGuard.Outcome slow = MoveGuard.simulate(g, new MoveGuard.Body(0.5, 0, 0.5, 0, -0.0784, SprintJump.RUN_V * 0.85, true, 0, 0, true), RUN_JUMP, true, 3);
        assertTrue(slow.end().z() < mid.end().z(), "the slow band lands shorter");
    }

    /** ac_d1_stair3：在第 1 级上朝西疾跑、要上南边第 2 级——疾跑跳沿朝向加 0.2，落到台阶西侧下面去：HARD（落低 / 摔伤） */
    @Test
    void misalignedJumpOnTheStairsFallsOffTheSide() {
        MoveGuardTest.Grid g = stairs();
        MoveGuard.Body west = running(0.5, 2, 3.5, 90);
        JumpSim.Verdict v = JumpSim.check(g, west, RUN_JUMP, 0, 1, 1);
        assertFalse(v.ok());
        assertTrue(v.why() == JumpSim.Why.LOW || v.why() == JumpSim.Why.FALL, v.toString());
        MoveGuard.Body south = running(0.5, 2, 3.5, 0);
        JumpSim.Verdict ok = JumpSim.check(g, south, RUN_JUMP, 0, 1, 1);
        assertTrue(ok.ok(), ok.toString());
        assertTrue(ok.outcome().end().y() >= 3 - 1e-6, "lands on a higher step");
    }

    /** 站在地上、贴着第 0 级起跳（撞墙就跳）：落在第 0 级上 */
    @Test
    void standingJumpOntoTheFirstStep() {
        MoveGuardTest.Grid g = stairs();
        MoveGuard.Body b = new MoveGuard.Body(0.5, 0, 1.69, 0, -0.0784, 0, true, 0, 0, false);
        JumpSim.Verdict v = JumpSim.check(g, b, new MoveGuard.Keys(1, 0, true, false, false), 0, 1, 0.8);
        assertTrue(v.ok(), v.toString());
        assertEquals(1, v.outcome().end().y(), 1e-6);
    }

    /** 一格宽的桥悬在虚空上，朝向偏 45° 疾跑跳：掉下去 */
    @Test
    void offTheBridgeIntoTheVoid() {
        MoveGuardTest.Grid g = new MoveGuardTest.Grid();
        g.bottom = 0;
        for (int z = -2; z <= 12; z++) g.block(0, 9, z);
        JumpSim.Verdict v = JumpSim.check(g, running(0.5, 10, 0.5, 45), RUN_JUMP, 0, 0, 4);
        assertEquals(JumpSim.Why.UNSAFE, v.why(), v.toString());
        assertTrue(JumpSim.check(g, running(0.5, 10, 0.5, 0), RUN_JUMP, 0, 0, 4).ok());
    }

    /** 跳下 4 格高的台：摔伤（落差 > 3） */
    @Test
    void jumpingDownFourBlocksHurts() {
        MoveGuardTest.Grid g = new MoveGuardTest.Grid().fill(-8, -1, -8, 8, -1, 16).fill(-8, 0, -8, 8, 3, 1);
        g.bottom = -64;
        JumpSim.Verdict v = JumpSim.check(g, running(0.5, 4, 0.5, 0), RUN_JUMP, 0, -4, 3);
        assertEquals(JumpSim.Why.FALL, v.why(), v.toString());
    }

    /** 平地上偏离走向 90° 跳：不掉下去但不在这一步的线上（SOFT 一类） */
    @Test
    void sidewaysOnFlatGroundIsOffLane() {
        MoveGuardTest.Grid g = new MoveGuardTest.Grid().fill(-8, -1, -8, 8, -1, 16);
        assertEquals(JumpSim.Why.OFF_LANE, JumpSim.check(g, running(0.5, 0, 0.5, 90), RUN_JUMP, 0, 0, 3).why());
    }
}
