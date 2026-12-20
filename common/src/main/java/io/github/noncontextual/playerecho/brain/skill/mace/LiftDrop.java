package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveCut;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/** 收翼落下：能不能收、落在哪 */
final class LiftDrop {
    private final FollowLift lift;

    LiftDrop(FollowLift lift) {
        this.lift = lift;
    }

    /** O11-KO-1 */
    long boostChecked = Long.MIN_VALUE;
    boolean boostClear;
    boolean boostToGoal(Snapshot s) {
        if (boostChecked < lift.started) {
            boostChecked = s.tick;
            boostClear = pathClear(s.self.pos, new Vec3(lift.goal.x(), lift.goal.y() + lift.climbAbove, lift.goal.z()));
        }
        return boostClear;
    }

    /** OR1126 #10 */
    boolean pathClear(Vec3 from, Vec3 to) {
        int n = Math.max(1, (int) Math.ceil(to.sub(from).length() / 2));
        if (n > 64) return false;
        for (int i = 1; i <= n; i++)
            if (!lift.glideClear.clear(from.add(to.sub(from).scale((i - 1.0) / n)), from.add(to.sub(from).scale((double) i / n)), 0)) return false;
        return true;
    }

    long cutAt = Long.MIN_VALUE / 2;
    boolean zoneCut(Snapshot s) {
        if (!s.mace.wearingElytra || s.mace.chestHotbar < 0 || lift.fireworkRequest.pending() || s.tick - cutAt <= 20) return false;
        // 纯滑翔、落差不到 SAFE_DROP 的沿口短程跳穿着鞘翅贴地滑到底（作者 11-17 录像场景 2：低 3 格，不放烟花、不换甲，着地竖直 −0.15、掉血 0）；
        // 风弹起跳（windLaunch）会把身体弹高十余格，不再走此豁免，过顶时由 zoneCut 正常换甲落入目标区，避免滑飞数十格
        if (lift.hop && lift.hopGlide && !lift.windLaunch && lift.hopStartY - lift.goal.y() <= FollowLift.SAFE_DROP) return false;
        return dropZone(s, lift.hop, lift.hop ? FollowLift.HOP_ZONE_XZ : FollowLift.ZONE_XZ) != null;
    }

    /**
     * 现在换回胸甲的落点（null = 不在区里 / 不安全）。hopRule = 短程跳（作者 11-17 录像场景 1）：上升中也算（高度按最高点），落点离对岸沿口至少 HOP_LIP 格——
     * 沿飞行方向往回 HOP_LIP 格、往前 ZONE_FOOTING 格都有地且安全；否则落点前后各 ZONE_FOOTING 格。xz = 落点离 goal 至多几格。
     * 碰撞查询：落点头上空、现在 → 最高点 → 落点这一路不撞
     */
    Vec3 dropZone(Snapshot s, boolean hopRule, double xz) {
        var drop = io.github.noncontextual.playerecho.brain.core.DiveCut.zoneDrop(s.self.pos, s.self.vel, lift.goal, s.self.hp, FollowLift.SAFE_DROP, hopRule);
        if (drop == null) return null;
        return lift.checkedDrop(s, drop, hopRule, xz);
    }

    boolean chestCut(Snapshot s) {
        return FollowLift.chestWindow(s, lift.goal) && FollowLift.chestLanding(s, lift.goal, lift.knownSupport.apply(lift.goal));
    }

    boolean landingContact(Snapshot s) {
        double above = s.self.pos.y() - lift.goal.y();
        return s.self.vel.y() < 0 && above >= -FollowLift.LAND_DY && above <= Math.max(1.5, -s.self.vel.y() * 2)
                && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, lift.goal) <= FollowLift.LAND_XZ;
    }

    /** Landing guidance alone: no rockets, phase changes or extension of the cleanup deadline. */
    void landingLook(SkillRun r, Snapshot s, IntentSink out) {
        double dist = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, lift.goal), above = s.self.pos.y() - lift.goal.y();
        double hv = Math.hypot(s.self.vel.x(), s.self.vel.z()), yaw = lift.yawToGoal(s);
        boolean approach = dist <= hv * 5 + 1;
        Vec3 aim = dist <= 1.5 && s.lift.leader != null ? s.lift.leader : lift.goal;
        double ax = aim.x() - s.self.pos.x(), az = aim.z() - s.self.pos.z();
        if (Math.hypot(ax, az) > 0.3) yaw = Ballistics.yawTo(ax, az);
        double pitch = approach && above > 0.5 ? 89 : Math.max(10, Math.min(60, Ballistics.pitchTo(ax, lift.goal.y() + 0.8 - s.self.eye.y(), az)));
        FollowLift.look(r, out, s, yaw, pitch);
    }

    /** 诊断（11-17 DIVE_LEAD 对账）：换甲那一 tick 的推演落点（LEAD 0 / LEAD 2 / DiveCut.cut 自己的） */
    double[] cutP0, cutP2, cutPc;
    Vec3 cutGoal;
}
