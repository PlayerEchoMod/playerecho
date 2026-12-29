package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot.BodyBox;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.List;

/** Full-draw arrow segments, clipped at the first target hit, or PAST blocks beyond the target range when the path misses the target box. */
public final class ArrowRisk {
    private ArrowRisk() {}

    /** 原版 Projectile.getMovementToShoot：弓 / 三叉戟 inaccuracy 1，单位方向每个分量加 triangle(0, 0.0172275)，偏出量随飞行距离线性增长 */
    static final double SPREAD = io.github.noncontextual.playerecho.brain.core.Thrown.SPREAD;
    /** 预测碰不到目标盒子的那一支照样往前飞：目标距离后再查这么多格（12-01 乱战录像，目标身后 1–4 格的自己人中箭） */
    static final double PAST = 4;

    public record MovingBox(BodyBox box, double vx, double vy, double vz) {}

    public static boolean blocked(Vec3 muzzle, Vec3 velocity, double range, BodyBox target, List<BodyBox> allies) {
        return blocked(muzzle, velocity, range, target, allies, null);
    }

    public static boolean blockedBolt(Vec3 muzzle, Vec3 direction, double range, BodyBox target, List<MovingBox> allies) {
        return blocked(muzzle, direction.scale(Ballistics.CROSSBOW_ARROW_SPEED), range, target, null, allies);
    }

    private static boolean blocked(Vec3 muzzle, Vec3 velocity, double range, BodyBox target,
                                   List<BodyBox> fixed, List<MovingBox> moving) {
        int count = moving == null ? fixed.size() : moving.size();
        if (count == 0 || !(range > 0)) return false;
        double x = muzzle.x(), y = muzzle.y(), z = muzzle.z();
        double vx = velocity.x(), vy = velocity.y(), vz = velocity.z();
        double travelled = 0, limit = target == null && moving == null ? range : range + PAST;
        for (int age = 1; age <= 200; age++) {
            double step = Math.sqrt(vx * vx + vz * vz + (moving == null ? 0 : vy * vy));
            double fraction = step > 0 ? Math.min(1, (limit - travelled) / step) : 1;
            double dx = vx * fraction, dy = vy * fraction, dz = vz * fraction;
            // ProjectileUtil.getToleranceMargin: a new arrow has no extra margin for its first two ticks.
            double margin = Math.max(0f, Math.min(.3f, (age - 2) / 20f));
            double pad = margin + SPREAD * (travelled + step * fraction);
            double enemy = target == null ? Double.POSITIVE_INFINITY : hit(x, y, z, dx, dy, dz, target, margin);
            double stop = Math.min(1, enemy);
            for (int i = 0; i < count; i++) {
                if (moving == null) {
                    if (hit(x, y, z, dx, dy, dz, fixed.get(i), pad) <= stop) return true;
                } else {
                    var m = moving.get(i);
                    double t = age - 1;
                    if (hit(x - t * m.vx, y - t * m.vy, z - t * m.vz,
                            dx - fraction * m.vx, dy - fraction * m.vy, dz - fraction * m.vz, m.box, pad) <= stop) return true;
                }
            }
            if (enemy <= 1 || fraction < 1 || (travelled += step) >= limit) return false;
            x += dx;
            y += dy;
            z += dz;
            vx *= Ballistics.ARROW_DRAG;
            vy = vy * Ballistics.ARROW_DRAG - Ballistics.ARROW_GRAVITY;
            vz *= Ballistics.ARROW_DRAG;
        }
        return false;
    }

    /** First contact fraction on this movement segment; infinity means no intersection. */
    private static double hit(double x, double y, double z, double dx, double dy, double dz, BodyBox b, double margin) {
        double lo = 0, hi = 1;
        if (Math.abs(dx) < 1e-12) {
            if (x < b.minX() - margin || x > b.maxX() + margin) return Double.POSITIVE_INFINITY;
        } else {
            double a = (b.minX() - margin - x) / dx, end = (b.maxX() + margin - x) / dx;
            lo = Math.max(lo, Math.min(a, end)); hi = Math.min(hi, Math.max(a, end));
            if (lo > hi) return Double.POSITIVE_INFINITY;
        }
        if (Math.abs(dy) < 1e-12) {
            if (y < b.minY() - margin || y > b.maxY() + margin) return Double.POSITIVE_INFINITY;
        } else {
            double a = (b.minY() - margin - y) / dy, end = (b.maxY() + margin - y) / dy;
            lo = Math.max(lo, Math.min(a, end)); hi = Math.min(hi, Math.max(a, end));
            if (lo > hi) return Double.POSITIVE_INFINITY;
        }
        if (Math.abs(dz) < 1e-12) {
            if (z < b.minZ() - margin || z > b.maxZ() + margin) return Double.POSITIVE_INFINITY;
        } else {
            double a = (b.minZ() - margin - z) / dz, end = (b.maxZ() + margin - z) / dz;
            lo = Math.max(lo, Math.min(a, end)); hi = Math.min(hi, Math.max(a, end));
            if (lo > hi) return Double.POSITIVE_INFINITY;
        }
        return lo;
    }
}
