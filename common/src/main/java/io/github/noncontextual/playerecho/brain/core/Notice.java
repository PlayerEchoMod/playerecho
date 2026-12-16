package io.github.noncontextual.playerecho.brain.core;

/** "注意到"的几何判定（docs/SKILLS.md §3.7.2）：other 在 self 朝向的水平半角 halfDeg 以内 */
public final class Notice {
    private Notice() {}

    /** yaw 为原版约定（0 = +z，90 = −x） */
    public static boolean inView(Vec3 self, float yaw, Vec3 other, double halfDeg) {
        double dx = other.x() - self.x(), dz = other.z() - self.z();
        if (dx * dx + dz * dz < 1e-6) return true;
        double bearing = Ballistics.yawTo(dx, dz);
        return Math.abs(Angles.wrap(bearing - yaw)) <= halfDeg;
    }

    /** 屏幕宽高比（16:9） */
    public static final double ASPECT = 16.0 / 9.0;

    /**
     * 原版视野设置（"视场"滑条）是竖直视角：GameRenderer.getBasicProjectionMatrix 用 Matrix4f.perspective(fov × π/180, 宽 / 高, …)。
     * 竖直半角 = fov / 2；水平半角 = atan(tan(fov / 2) × 宽高比)。fov 90、16:9 → 水平半角约 60.6°
     */
    public static double horizontalHalf(double fovDeg, double aspect) {
        return Math.toDegrees(Math.atan(Math.tan(Math.toRadians(fovDeg / 2)) * aspect));
    }

    public static double verticalHalf(double fovDeg) {
        return fovDeg / 2;
    }

    /**
     * other 在 self 的屏幕上（透视视锥：相机坐标里 |右| / 前 ≤ tan(水平半角)、|上| / 前 ≤ tan(竖直半角)、前 &gt; 0）。
     * yaw / pitch 为原版约定（pitch 正 = 低头）
     */
    public static boolean onScreen(Vec3 self, float yaw, float pitch, Vec3 other, double hHalf, double vHalf) {
        double dx = other.x() - self.x(), dy = other.y() - self.y(), dz = other.z() - self.z();
        return dx * dx + dy * dy + dz * dz < 1e-6 || onScreenBox(self, yaw, pitch, other, other, hHalf, vHalf);
    }

    /** 视锥五个平面的法线均朝内。任一平面连盒子最靠内的顶点都排除，整盒就出屏。 */
    public static boolean onScreenBox(Vec3 eye, float yaw, float pitch, Vec3 min, Vec3 max, double hHalf, double vHalf) {
        if (eye.x() >= min.x() && eye.x() <= max.x() && eye.y() >= min.y() && eye.y() <= max.y()
                && eye.z() >= min.z() && eye.z() <= max.z()) return true;
        double y = Math.toRadians(yaw), x = Math.toRadians(pitch);
        double sy = Math.sin(y), cy = Math.cos(y), sp = Math.sin(x), cp = Math.cos(x);
        double fx = -sy * cp, fy = -sp, fz = cy * cp;
        if (support(eye, min, max, fx, fy, fz) <= 0) return false;
        // 侧面法线 = 前 × tan(半角) ± 右或上。
        double h = Math.tan(Math.toRadians(hHalf)), v = Math.tan(Math.toRadians(vHalf));
        double rx = -cy, rz = -sy, ux = -sy * sp, uy = cp, uz = cy * sp;
        return support(eye, min, max, h * fx + rx, h * fy, h * fz + rz) >= 0
                && support(eye, min, max, h * fx - rx, h * fy, h * fz - rz) >= 0
                && support(eye, min, max, v * fx + ux, v * fy + uy, v * fz + uz) >= 0
                && support(eye, min, max, v * fx - ux, v * fy - uy, v * fz - uz) >= 0;
    }

    private static double support(Vec3 eye, Vec3 min, Vec3 max, double nx, double ny, double nz) {
        return nx * ((nx >= 0 ? max.x() : min.x()) - eye.x())
                + ny * ((ny >= 0 ? max.y() : min.y()) - eye.y())
                + nz * ((nz >= 0 ? max.z() : min.z()) - eye.z());
    }
}
