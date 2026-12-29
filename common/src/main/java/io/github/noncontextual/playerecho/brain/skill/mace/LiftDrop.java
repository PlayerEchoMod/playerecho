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

    private java.util.function.Function<Vec3, DiveCut.Footing> footing = at -> DiveCut.Footing.UNKNOWN;
    private record CheckedDrop(long tick, Object context, Object life, Vec3 pos, Vec3 vel, Vec3 land, boolean hopRule) {}
    private CheckedDrop checkedDrop;
    private DiveCut.Support cutSupport = DiveCut.Support.UNKNOWN;

    void footing(java.util.function.Function<Vec3, DiveCut.Footing> observed) {
        footing = observed;
        checkedDrop = null;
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
    private long previewAt = Long.MIN_VALUE;
    private Vec3 previewGoal, previewPos, previewVel;
    private boolean previewHop;
    private double previewHp;
    private DiveCut.Drop preview;

    private DiveCut.Drop project(Snapshot s, boolean hop) {
        var me = s.self;
        if (previewAt != s.tick || previewGoal != lift.goal || previewHop != hop
                || previewPos != me.pos || previewVel != me.vel || previewHp != me.hp) {
            previewAt = s.tick;
            previewGoal = lift.goal;
            previewHop = hop;
            previewPos = me.pos;
            previewVel = me.vel;
            previewHp = me.hp;
            preview = DiveCut.zoneDrop(me.pos, me.vel, lift.goal, me.hp, FollowLift.SAFE_DROP, hop);
        }
        return preview;
    }

    /** COMPOSE1227 */
    boolean landingBusy(Snapshot s) {
        if (lift.goal == null || landingContact(s)) return true;
        if (!s.mace.wearingElytra || s.mace.chestHotbar < 0) return false;
        if (FollowLift.chestWindow(s, lift.goal)) return true;
        if (s.tick - cutAt <= 20) return false;
        var me = s.self;
        if (me.fireworkBoostLeft <= 0 && DiveCut.cutWindow(me.pos, me.vel, lift.goal, me.hp, FollowLift.SAFE_DROP)) return true;
        var drop = project(s, false);
        return drop != null && Vec3.horizontalDistance(drop.land(), lift.goal) <= ZONE_XZ;
    }

    // DIRECTROUTE1228
    private static final double ZONE_XZ = io.github.noncontextual.playerecho.brain.control.route.Primitives.ARRIVAL_ZONE, ZONE_FOOTING = 0.6;

    private Vec3 checkedDrop(Snapshot s, DiveCut.Drop drop, boolean hopRule, double xz) {
        Vec3 land = drop.land(), top = drop.top();
        if (Vec3.horizontalDistance(land, lift.goal) > xz) return null;
        var key = new CheckedDrop(s.tick, s.lift.contextKey, s.lift.lifeKey, s.self.pos, s.self.vel, land, hopRule);
        if (key.equals(checkedDrop)) return DiveCut.supported(drop.contact(), cutSupport, land.y()) ? land : null;
        checkedDrop = key;
        cutSupport = DiveCut.Support.UNKNOWN;
        Vec3 floor = new Vec3(land.x(), land.y() + 0.05, land.z()), down = new Vec3(land.x(), land.y() + 0.1, land.z());
        if (!lift.glideClear.clear(floor, new Vec3(land.x(), land.y() + 1.2, land.z()), 0)
                || !(top == s.self.pos ? pathClear(s.self.pos, down) : pathClear(s.self.pos, top) && pathClear(top, down))) return null;
        double hv = s.self.vel.horizontalLength();
        double ux = hv > 1e-6 ? s.self.vel.x() / hv : 0, uz = hv > 1e-6 ? s.self.vel.z() / hv : 0;
        String world = null;
        var tops = new java.util.ArrayList<DiveCut.Top>();
        for (double k : hopRule ? new double[]{-FollowLift.HOP_LIP, -1.0, -0.5, 0, ZONE_FOOTING} : new double[]{-ZONE_FOOTING, 0, ZONE_FOOTING}) {
            Vec3 at = new Vec3(land.x() + ux * k, land.y() + 0.05, land.z() + uz * k);
            if (lift.glideClear.clear(at, new Vec3(at.x(), land.y() - 0.4, at.z()), 0)) return null;
            DiveCut.Footing observed = footing.apply(new Vec3(at.x(), land.y(), at.z()));
            if (!observed.safe()) return null;
            if (world == null) world = observed.support().world();
            tops.addAll(observed.support().in(world).tops());
        }
        DiveCut.Support support = new DiveCut.Support(world, tops);
        cutSupport = support;
        return DiveCut.supported(drop.contact(), support, land.y()) ? land : null;
    }

    boolean zoneCut(Snapshot s) {
        if (!s.mace.wearingElytra || s.mace.chestHotbar < 0 || lift.fireworkRequest.pending() || s.tick - cutAt <= 20) return false;
        // 纯滑翔、落差不到 SAFE_DROP 的沿口短程跳穿着鞘翅贴地滑到底（作者 11-17 录像场景 2：低 3 格，不放烟花、不换甲，着地竖直 −0.15、掉血 0）；
        // 风弹起跳（windLaunch）会把身体弹高十余格，不再走此豁免，过顶时由 zoneCut 正常换甲落入目标区，避免滑飞数十格
        if (lift.hop && lift.hopGlide && !lift.windLaunch && lift.hopStartY - lift.goal.y() <= FollowLift.SAFE_DROP) return false;
        return dropZone(s, lift.hop, lift.hop ? FollowLift.HOP_ZONE_XZ : ZONE_XZ) != null;
    }

    /**
     * 现在换回胸甲的落点（null = 不在区里 / 不安全）。hopRule = 短程跳（作者 11-17 录像场景 1）：上升中也算（高度按最高点），落点离对岸沿口至少 HOP_LIP 格——
     * 沿飞行方向往回 HOP_LIP 格、往前 ZONE_FOOTING 格都有地且安全；否则落点前后各 ZONE_FOOTING 格。xz = 落点离 goal 至多几格。
     * 碰撞查询：落点头上空、现在 → 最高点 → 落点这一路不撞
     */
    Vec3 dropZone(Snapshot s, boolean hopRule, double xz) {
        var drop = project(s, hopRule);
        if (drop == null) return null;
        return checkedDrop(s, drop, hopRule, xz);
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
