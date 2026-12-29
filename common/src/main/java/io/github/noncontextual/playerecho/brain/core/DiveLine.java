package io.github.noncontextual.playerecho.brain.core;

/**
 * W3 R3 L3：战斗俯冲 / 冲锋（ElytraFlight 爬升 / 俯冲、ElytraSpear）的直线计划：自己 → 目标，宿主在开始、目标挪远、转向时排一次（门限在 RouteParams），
 * 净空走廊同航线（FlightPlan，高度图）。blockedAt = 沿线第一处低于地形高度的距离（格；没有 = ∞）。执行只比这份计划，不读世界；
 * 绕 / 越 / 放弃落地由技能自己的选择按效用比（L5），这里只给事实与撞墙的预计伤害
 */
public record DiveLine(FlightPlan plan, Vec3 target, double yaw, double blockedAt) {
    /** 原版撞墙伤害：撞上时水平速度 × 10 − 3（GlideHop.WALL_SPEED 以下为 0） */
    public static double wallDamage(double hv) {
        return Math.max(0, hv * 10 - 3);
    }

    /**
     * 滑翔中朝 yaw 飞 dist 格、水平速度 hv，撞墙要掉多少血（过保护）：没转过去就先撞上正前方的，按现在的速度算。
     * 墙看 DescendView.walls；没看（站在地上）当没有墙
     */
    public static double crash(Snapshot s, double yaw, double dist, double hv) {
        double now = s.self.vel.horizontalLength(), course = Ballistics.yawTo(s.self.vel.x(), s.self.vel.z());
        boolean late = now > 0 && s.descend.wall(course) < now * Ballistics.turnTicks(s.lift.flightTurnTicks, Math.abs(Angles.wrap(yaw - course)));
        return Ballistics.protect(late ? wallDamage(now) : dist > s.descend.wall(yaw) ? wallDamage(hv) : 0, s.mace.protection);
    }

    /** 从 at 沿这条线还有几格撞上（不在线上 / 没挡 = ∞） */
    public double ahead(Vec3 at) {
        if (!Double.isFinite(blockedAt)) return Double.POSITIVE_INFINITY;
        Vec3 a = plan.points().get(0), b = plan.points().get(1);
        double dx = b.x() - a.x(), dz = b.z() - a.z(), len = Math.hypot(dx, dz);
        double along = len < 1e-6 ? 0 : ((at.x() - a.x()) * dx + (at.z() - a.z()) * dz) / len;
        return Math.max(0, blockedAt - along);
    }

    /** 照现在的水平速度沿线飞下去，turnTicks 内撞上的预计伤害（turnTicks 之后够转开，记 0） */
    public double wallHitCost(Vec3 at, Vec3 vel, int turnTicks) {
        double hv = Math.hypot(vel.x(), vel.z()), d = ahead(at);
        return Double.isFinite(d) && hv > 1e-6 && d / hv <= turnTicks ? wallDamage(hv) : 0;
    }
}
