package io.github.noncontextual.playerecho.brain.core;

/**
 * LOOK 的取值：本 tick 把准星转向世界坐标 at（输入层按执行时的眼睛位置换算 yaw / pitch，再经 AimModel）。
 * tolDeg：目标在屏幕上的角半径，&gt; 0 时 AimModel 做视觉修正（准星漂出目标就修，docs/SKILLS.md §3.7.3）；
 * steady：没有要跟的目标（看路、环顾），AimModel 不加跟踪漂移。
 */
public record Aim(Vec3 at, double tolDeg, boolean steady, Box box) {
    public Aim(Vec3 at) {
        this(at, 0, false, null);
    }

    public Aim(Vec3 at, double tolDeg, boolean steady) {
        this(at, tolDeg, steady, null);
    }

    /** 没有 box 时与加 box 之前的记录同一个写法（IdleComposeTest 的输出指纹按 Intent.toString 算） */
    @Override
    public String toString() {
        return "Aim[at=" + at + ", tolDeg=" + tolDeg + ", steady=" + steady + (box == null ? "]" : ", box=" + box + "]");
    }

    /** 跟着目标瞄：tolDeg = 目标的角半径 */
    public static Aim track(Vec3 at, double tolDeg) {
        return new Aim(at, tolDeg, false, null);
    }

    /** 跟着目标瞄，视觉修正按目标碰撞箱在屏幕上的范围判（F6c）；box 为 null 时同 track(at, tolDeg) */
    public static Aim track(Vec3 at, double tolDeg, Box box) {
        return new Aim(at, tolDeg, false, box);
    }

    /**
     * 目标碰撞箱在屏幕上的范围，相对"看向 at"的朝向（度）：准星偏航 − 看向 at 的偏航在 [yawLo, yawHi]、俯仰差在 [pitchLo, pitchHi] 内 = 准星在箱子上
     * （F6c，docs/design/shield_axe_093.md F6：瞄点贴着箱子边时，以瞄点为圆心、整箱角半径为半径的圆一侧伸出箱子外）
     */
    public record Box(double yawLo, double yawHi, double pitchLo, double pitchHi) {
        /** 准星偏差（当前朝向 − 看向 at 的朝向；偏航已取最短差）落在箱子上 */
        public boolean contains(double dYaw, double dPitch) {
            return dYaw >= yawLo && dYaw <= yawHi && dPitch >= pitchLo && dPitch <= pitchHi;
        }
    }

    /**
     * 从 eye 看脚下在 feet、半宽 halfWidth、高 height 的碰撞箱，相对看向 at 的朝向的范围：偏航取四个竖棱的方位，俯仰取顶面与底面在
     * 箱子水平最近点处的仰角。眼睛在箱子水平投影内（方位退化）时为 null
     */
    public static Box boxAround(Vec3 eye, Vec3 at, Vec3 feet, double halfWidth, double height) {
        double nx = Math.max(feet.x() - halfWidth, Math.min(eye.x(), feet.x() + halfWidth)), nz = Math.max(feet.z() - halfWidth, Math.min(eye.z(), feet.z() + halfWidth));
        double hd = Math.hypot(nx - eye.x(), nz - eye.z());
        if (hd < 1e-6) return null;
        double ry = yaw(eye, at.x(), at.z()), rp = Ballistics.pitchTo(at.x() - eye.x(), at.y() - eye.y(), at.z() - eye.z());
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (int sx = -1; sx <= 1; sx += 2)
            for (int sz = -1; sz <= 1; sz += 2) {
                double d = Angles.wrap(yaw(eye, feet.x() + sx * halfWidth, feet.z() + sz * halfWidth) - ry);
                lo = Math.min(lo, d);
                hi = Math.max(hi, d);
            }
        double top = Ballistics.pitchTo(feet.y() + height - eye.y(), hd), bottom = Ballistics.pitchTo(feet.y() - eye.y(), hd);
        return new Box(lo, hi, top - rp, bottom - rp);
    }

    private static double yaw(Vec3 eye, double x, double z) {
        return Ballistics.yawTo(x - eye.x(), z - eye.z());
    }

    /** 不跟目标的看：看路、环顾 */
    public static Aim steady(Vec3 at) {
        return new Aim(at, 0, true);
    }

    /** 半宽 halfWidth 的目标在水平距离 dist 处的角半径（度）；距离小于 0.5 按 0.5 */
    public static double angularRadius(double halfWidth, double dist) {
        return Math.toDegrees(Math.atan2(halfWidth, Math.max(0.5, dist)));
    }
}
