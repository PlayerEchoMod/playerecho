package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 牵引区（v3_contracts §7 作者裁定续，推广自驻扎区）：区心按命令取、巡逻路线折线最近点（含线段端点）、进线 / 外线滞回与出界事实、
 * 出界归队的只自卫承诺（原因 outOfScope）在区里怎么生效与解除。纯逻辑，不用 MC 类
 */
class LeashZoneBandTest {
    static final UUID A = new UUID(2, 2), B = new UUID(3, 3);
    static final int IA = 20, IB = 30;

    private static void near(Vec3 want, Vec3 got, String... why) {
        assertNotNull(got);
        assertTrue(want.sub(got).length() < 1e-9, "want " + want + " got " + got + " " + String.join(" ", why));
    }

    private static ConstraintChain.Fact at(int id, UUID u, double x, double z, boolean close) {
        return new ConstraintChain.Fact(id, u, new Vec3(x, 0, z), close, false);
    }

    /** 够得着且近期打过我的（只自卫放行的那种，fix-designs R3-6） */
    private static ConstraintChain.Fact attacker(int id, UUID u, double x, double z) {
        return new ConstraintChain.Fact(id, u, new Vec3(x, 0, z), true, true);
    }

    /** 区心：驻扎 = 驻扎点（SELF 本兵站格）；自由活动 = 给的活动点（POINT）或没给点时本兵自己的点（SELF）；跨维度就地点照用；巡逻 = 路线上离兵最近的点；跟随 / 攻击搜索点 / 无首领没有 */
    @Test
    void centreIsTakenPerCommand() {
        Vec3 hold = new Vec3(5, 64, 5), self = new Vec3(9, 64, 3);
        List<Vec3> route = List.of(new Vec3(0, 64, 0), new Vec3(20, 64, 0));
        assertEquals(hold, LeashZoneBand.centre(OrderView.Anchor.SELF, hold, null, false, self), "hold point / own point");
        assertEquals(hold, LeashZoneBand.centre(OrderView.Anchor.POINT, hold, null, false, self), "free-roam activity point");
        assertEquals(hold, LeashZoneBand.centre(OrderView.Anchor.LOCAL, hold, null, false, self), "cross-dimension local point");
        near(new Vec3(9, 64, 0), LeashZoneBand.centre(OrderView.Anchor.ROUTE, route.get(1), route, false, self), "patrol: nearest route point to the soldier");
        assertEquals(route.get(1), LeashZoneBand.centre(OrderView.Anchor.ROUTE, route.get(1), List.of(), false, self), "empty route falls back to the waypoint");
        assertNull(LeashZoneBand.centre(OrderView.Anchor.LEADER, hold, null, false, self), "follow uses the view circle, not a leash");
        assertNull(LeashZoneBand.centre(OrderView.Anchor.SEARCH, hold, null, false, self));
        assertNull(LeashZoneBand.centre(OrderView.Anchor.NONE, hold, null, false, self));
    }

    /** 折线最近点：线段内部取垂足，越过两端取端点；loop 时首尾那一段也算；单点就是它本身；空为 null */
    @Test
    void nearestPointOnThePatrolPolylineIncludesSegmentEnds() {
        List<Vec3> r = List.of(new Vec3(0, 0, 0), new Vec3(10, 0, 0), new Vec3(10, 0, 10));
        near(new Vec3(5, 0, 0), LeashZoneBand.nearestOnRoute(r, false, new Vec3(5, 0, 3)));
        assertEquals(new Vec3(0, 0, 0), LeashZoneBand.nearestOnRoute(r, false, new Vec3(-4, 0, 2)), "before the first point: the start end");
        assertEquals(new Vec3(10, 0, 10), LeashZoneBand.nearestOnRoute(r, false, new Vec3(14, 0, 15)), "past the last point: the far end");
        near(new Vec3(10, 0, 5), LeashZoneBand.nearestOnRoute(r, false, new Vec3(12, 0, 5)));
        assertEquals(new Vec3(10, 0, 0), LeashZoneBand.nearestOnRoute(r, false, new Vec3(13, 0, -3)), "the corner is the end of both segments");
        near(new Vec3(10, 0, 8), LeashZoneBand.nearestOnRoute(r, false, new Vec3(3, 0, 8)), "open line: no closing segment");
        near(new Vec3(5.5, 0, 5.5), LeashZoneBand.nearestOnRoute(r, true, new Vec3(3, 0, 8)), "loop: the closing segment counts");
        near(new Vec3(4, 0, 0), LeashZoneBand.nearestOnRoute(List.of(new Vec3(0, 0, 0), new Vec3(10, 0, 0)), true, new Vec3(4, 0, 6)),
                "a two-point loop is the same single segment");
        assertEquals(new Vec3(1, 2, 3), LeashZoneBand.nearestOnRoute(List.of(new Vec3(1, 2, 3)), false, new Vec3(50, 0, 0)));
        assertEquals(new Vec3(1, 2, 3), LeashZoneBand.nearestOnRoute(List.of(new Vec3(1, 2, 3), new Vec3(1, 2, 3)), false, new Vec3(50, 0, 0)),
                "a zero-length segment is its point");
        assertNull(LeashZoneBand.nearestOnRoute(List.of(), false, Vec3.ZERO));
        Vec3 up = LeashZoneBand.nearestOnRoute(List.of(new Vec3(0, 0, 0), new Vec3(0, 10, 0)), false, new Vec3(3, 4, 0));
        near(new Vec3(0, 4, 0), up, "three-dimensional like the zone");
    }

    /** 滞回与出界：获取看进线、保留看外线；在带里的不算出界，已知在外线外的才记 rejected，fresh 清；位置未知的不算 */
    @Test
    void hysteresisAndTheRejectedFact() {
        LeashZoneBand z = new LeashZoneBand();
        z.update(Vec3.ZERO, 16, null, Vec3.ZERO, 2.5);
        assertTrue(z.allows(at(IA, A, 12, 0, false), false));
        assertFalse(z.allows(at(IA, A, 14, 0, false), false), "in the band: not acquired");
        assertFalse(z.rejected(), "the band is not out of scope");
        assertTrue(z.allows(at(IA, A, 15.5, 0, false), true), "in the band: kept");
        assertFalse(z.allows(at(IA, A, 16.5, 0, false), true), "beyond the outer line: dropped");
        assertTrue(z.rejected());
        z.fresh();
        assertFalse(z.rejected());
        assertFalse(z.allows(at(IA, A, 30, 0, false), false), "seen beyond the outer line: not acquired");
        assertTrue(z.rejected(), "a known enemy beyond the outer line is out of scope even when only seen");
        z.fresh();
        assertFalse(z.allows(new ConstraintChain.Fact(IA, A, null, false, false), true));
        assertFalse(z.rejected(), "unknown position is not out of scope");
        z.update(Vec3.ZERO, 16, A, Vec3.ZERO, 2.5);
        assertTrue(z.allows(at(IA, A, 60, 0, false), false), "the named attack target is exempt");
        assertFalse(z.rejected());
    }

    /**
     * 出界归队（需要层按 outOfScope 开，ReturnCommitment.begin）：只自卫承诺中本区放行、由 DefendOnly 只留够得着的；targetLost 不置承诺；
     * 自己在区外没有承诺也只自卫；攻击指令的目标除外
     */
    @Test
    void outOfScopeReturnIsDefendOnlyInsideTheZone() {
        ReturnCommitment ret = new ReturnCommitment();
        LeashZoneBand z = new LeashZoneBand(ret);
        FollowCombatScope follow = new FollowCombatScope(ret);
        ConstraintChain.DefendOnly defend = new ConstraintChain.DefendOnly(follow, z);
        ConstraintChain chain = new ConstraintChain(List.of(defend, z), List.of());
        assertFalse(defend.active(), "neither follow nor a leash");
        z.update(Vec3.ZERO, 16, null, new Vec3(10, 0, 0), 2.5);
        assertTrue(defend.active());
        assertFalse(z.defendOnly(A));
        assertTrue(chain.allows(at(IA, A, 8, 0, false), false), "normal acquisition inside the inner line");
        ret.begin(0, ReturnCommitment.Reason.TARGET_LOST);
        assertFalse(z.defendOnly(A), "target lost: walk back without the defend-only commitment");
        ret.begin(1, ReturnCommitment.Reason.OUT_OF_SCOPE);
        assertTrue(ret.defending());
        assertTrue(z.defendOnly(A));
        assertFalse(chain.allows(at(IA, A, 8, 0, false), false), "returning: an enemy out of reach is not taken even inside the zone");
        assertTrue(chain.allows(attacker(IB, B, 11, 0), false), "returning: a close attacker is let through (hit back)");
        assertTrue(chain.allows(attacker(IB, B, 40, 0), false), "even beyond the outer line when it is close");
        assertFalse(chain.allows(at(IB, B, 11, 0, true), false), "returning: close but never hit me is not taken (R3-6)");
        assertFalse(z.rejected(), "the zone does not record out-of-scope while returning");
        z.update(Vec3.ZERO, 16, A, new Vec3(10, 0, 0), 2.5);
        assertFalse(z.defendOnly(A), "the named attack target is not defend-only");
        assertTrue(z.defendOnly(B));
        // 自己在区外、没有承诺：只自卫，且是出界事实
        ret.release();
        z.update(Vec3.ZERO, 16, null, new Vec3(0, 0, 17), 2.5);
        assertTrue(z.beyond());
        assertTrue(z.defendOnly(A));
        z.update(Vec3.ZERO, 16, null, new Vec3(0, 0, 15), 2.5);
        assertFalse(z.beyond());
        assertFalse(z.defendOnly(A));
        z.update(Vec3.ZERO, 16, A, new Vec3(0, 0, 40), 2.5);
        assertFalse(z.beyond(), "chasing a named target out of the zone is not out of scope");
        z.update(Vec3.ZERO, 16, null, null, 2.5);
        assertFalse(z.beyond(), "unknown own position");
    }

    /** 承诺解除：回到区心 arrive 内（水平）才解除，路上不解除；有攻击指令时不按到位解除；区关掉（换命令 / 攻击）当 tick 解除；不在区里时不碰别处的承诺 */
    @Test
    void commitmentIsReleasedOnArrivalOrWhenTheZoneTurnsOff() {
        ReturnCommitment ret = new ReturnCommitment();
        LeashZoneBand z = new LeashZoneBand(ret);
        z.update(Vec3.ZERO, 16, null, new Vec3(14, 0, 0), 2.5);
        ret.begin(0, ReturnCommitment.Reason.OUT_OF_SCOPE);
        for (int x = 14; x > 2; x--) {
            z.update(Vec3.ZERO, 16, null, new Vec3(x, 0, 0), 2.5);
            assertTrue(ret.defending(), "on the way back at " + x);
        }
        z.update(Vec3.ZERO, 16, A, new Vec3(1, 0, 0), 2.5);
        assertTrue(ret.defending(), "an attack order does not count as arriving");
        z.update(Vec3.ZERO, 16, null, new Vec3(2, 9, 1), 2.5);
        assertFalse(ret.defending(), "arrival is horizontal, within the follow radius");
        ret.begin(1, ReturnCommitment.Reason.OUT_OF_SCOPE);
        z.update(null, 16, null, new Vec3(10, 0, 0), 2.5);
        assertFalse(ret.defending(), "the zone turned off (new order / attack): released");
        assertFalse(z.active());
        // 跟随时本区一直不生效：不碰跟随的承诺
        ret.begin(2, ReturnCommitment.Reason.OUT_OF_SCOPE);
        z.update(null, 16, null, new Vec3(10, 0, 0), 2.5);
        z.update(Vec3.ZERO, 0, null, new Vec3(10, 0, 0), 2.5);
        assertTrue(ret.defending(), "an inactive zone leaves the follow commitment alone");
        assertFalse(z.defendOnly(A));
    }

    /** 进线 = 外线 − 3，不小于外线一半（牵引 8–32 → 进线 5–29） */
    @Test
    void pickupLineIsLeashMinusThreeNotBelowHalf() {
        assertEquals(13, LeashZoneBand.enter(16), 1e-9);
        assertEquals(5, LeashZoneBand.enter(8), 1e-9);
        assertEquals(29, LeashZoneBand.enter(32), 1e-9);
        assertEquals(2.5, LeashZoneBand.enter(5), 1e-9);
    }

    @Test
    void writtenRadiusPicksUpInsideAndChasesHalfAgainFurther() {
        double[][] want = {{4, 12}, {8, 16}, {16, 24}, {24, 36}, {32, 48}, {64, 80}};
        for (double[] w : want) assertEquals(w[1], LeashZoneBand.chase(w[0]), 1e-9);
        LeashZoneBand z = new LeashZoneBand();
        z.pick(16);
        z.update(Vec3.ZERO, LeashZoneBand.chase(16), null);
        assertEquals(16, z.enter(), 1e-9);
        assertTrue(z.within(new Vec3(15.9, 0, 0), false) && !z.within(new Vec3(16.1, 0, 0), false), "new targets only inside the written radius");
        assertTrue(z.within(new Vec3(23.9, 0, 0), true) && !z.within(new Vec3(24.1, 0, 0), true), "a taken target is chased to the outer line");
    }

    @Test
    void followRadiusPicksUpInsideAndKeepsChasing() {
        FollowCombatScope s = new FollowCombatScope();
        s.pick(16);
        s.update(new Object(), A, "w", true, Vec3.ZERO, Vec3.ZERO, LeashZoneBand.chase(16), null, 2.5);
        ConstraintChain.FollowScope rule = new ConstraintChain.FollowScope(s);
        var id = java.util.UUID.randomUUID();
        var at20 = new ConstraintChain.Fact(1, id, new Vec3(20, 0, 0), false, false);
        assertFalse(rule.allows(at20, false));
        assertFalse(rule.rejected(), "not picked yet is not out of scope");
        assertTrue(rule.allows(at20, true));
        assertTrue(rule.allows(new ConstraintChain.Fact(1, id, new Vec3(15, 0, 0), false, false), false));
        assertFalse(rule.allows(new ConstraintChain.Fact(1, id, new Vec3(25, 0, 0), false, false), true));
    }

    @org.junit.jupiter.api.Test
    void freeRoamLeashCoversTheRoamRadiusPlusThree() {
        org.junit.jupiter.api.Assertions.assertEquals(23, LeashZoneBand.freeLeash(16, 20), 1e-9);
        org.junit.jupiter.api.Assertions.assertEquals(30, LeashZoneBand.freeLeash(30, 20), 1e-9);
    }
}
