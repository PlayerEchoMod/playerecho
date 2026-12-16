package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * F6b（AC-AIM-TRACK-1 ③，docs/design/shield_axe_093.md F6）：瞄点前置自己的移动。转头下一 tick 才生效，那时自己已按上一 tick 的水平位移又走了一步；
 * 档 3 前置整步、档 2 半步、档 1 不前置。没在动时与改前（EnemyView.nearestPoint）逐位相同。
 */
class AimSelfLeadTest {
    private static Fix fix(double tierAim, Vec3 lastMove) {
        Fix f = new Fix();
        f.habits.nums.put("tier.aim", tierAim);
        f.snap.self.eye = new Vec3(0, 1.62, 0);
        f.snap.self.lastMove = lastMove;
        Snapshot.EnemyView t = f.target();
        // 对手在右前方，瞄点按水平最近点截在箱子侧边上（眼睛横向在箱子外，自己横移时瞄点不跟着眼睛平移）
        t.pos = new Vec3(1.0, 0, 2.5);
        t.eye = new Vec3(1.0, 1.62, 2.5);
        t.onGround = true;
        t.viewDelay = 4;
        t.estVel = new Vec3(0.1, 0, 0);
        return f;
    }

    private static double yaw(Vec3 from, Vec3 to) {
        return Math.toDegrees(Math.atan2(-(to.x() - from.x()), to.z() - from.z()));
    }

    @Test
    void frozenAimUsesTheObservedPoseEvenAfterTheHostUpdatesItsSnapshot() {
        var aim = ContentRegistry.get().skill("aim");
        for (int tier = 1; tier <= aim.maxTier; tier++) {
            Fix f = fix(tier, new Vec3(0.25, 0, 0));
            f.target().onGround = false;
            f.target().webFeet = true;
            var context = f.ctx(aim.tier(Integer.toString(tier)));
            var expected = AimTrack.track(context, AimTrack.predictedPoint(context, f.target(), 1.5), 1.5);
            var frame = AimTrack.freeze(context);
            f.target().pos = Vec3.ZERO;
            f.snap.self.eye = Vec3.ZERO;
            assertEquals(expected, frame.compute());
        }
    }

    @Test
    void notMovingIsBitIdenticalToNearestPoint() {
        for (double tier : new double[]{1, 2, 3}) {
            Fix f = fix(tier, Vec3.ZERO);
            Vec3 at = AimTrack.predictedPoint(f.ctx(Fix.NONE), f.target(), 1.5);
            if (tier < 3) assertEquals(f.target().nearestPoint(f.snap.self.eye, 1.5), at, "档 " + tier);
            else assertEquals(f.target().boxPoint(f.snap.self.eye, AimTrack.predictedFeet(f.ctx(Fix.NONE), f.target(), 1.5)), at);
        }
    }

    @Test
    void tierThreeAimsFromWhereTheEyeWillBe() {
        Vec3 move = new Vec3(0.25, 0, 0);
        Fix f = fix(3, move);
        Vec3 at = AimTrack.predictedPoint(f.ctx(Fix.NONE), f.target(), 1.5);
        Vec3 eye = f.snap.self.eye, next = eye.add(move);
        Vec3 truth = f.target().boxPoint(next, AimTrack.predictedFeet(f.ctx(Fix.NONE), f.target(), 1.5));
        // 输入层从当前眼睛看 at 的朝向 = 从下一 tick 的眼睛看真瞄点的朝向
        assertEquals(yaw(next, truth), yaw(eye, at), 1e-9);
        Vec3 still = fix(3, Vec3.ZERO).target().boxPoint(eye, AimTrack.predictedFeet(fix(3, Vec3.ZERO).ctx(Fix.NONE), fix(3, Vec3.ZERO).target(), 1.5));
        assertTrue(Math.abs(yaw(eye, at) - yaw(eye, still)) > 2, "往 +x 走 0.25 格：瞄点朝向要多转约 6°");
    }

    @Test
    void tierTwoLeadsHalfTierOneNot() {
        Vec3 move = new Vec3(0.25, 0, 0);
        Fix two = fix(2, move), one = fix(1, move), still = fix(2, Vec3.ZERO);
        Vec3 eye = two.snap.self.eye;
        Vec3 half = eye.add(move.scale(0.5));
        Vec3 truth = two.target().boxPoint(half, AimTrack.predictedFeet(two.ctx(Fix.NONE), two.target(), 1.5));
        assertEquals(yaw(half, truth), yaw(eye, AimTrack.predictedPoint(two.ctx(Fix.NONE), two.target(), 1.5)), 1e-9);
        assertEquals(AimTrack.predictedPoint(still.ctx(Fix.NONE), still.target(), 1.5), AimTrack.predictedPoint(one.ctx(Fix.NONE), one.target(), 1.5),
                "档 1 不前置");
    }
}
