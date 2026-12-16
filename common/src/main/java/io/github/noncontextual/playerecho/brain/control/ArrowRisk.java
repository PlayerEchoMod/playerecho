package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot.BodyBox;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.List;

/** Full-draw arrow segments, clipped at the first target hit, or PAST blocks beyond the target range when the path misses the target box. */
public final class ArrowRisk {
    private ArrowRisk() {}

    /** 原版 Projectile.getMovementToShoot：弓 / 三叉戟 inaccuracy 1，单位方向每个分量加 triangle(0, 0.0172275)，偏出量随飞行距离线性增长 */
    static final double SPREAD = 0.0172275;
    /** 预测碰不到目标盒子的那一支照样往前飞：目标距离后再查这么多格（12-01 乱战录像，目标身后 1–4 格的自己人中箭） */
    static final double PAST = 4;

    public static boolean blocked(Vec3 muzzle, Vec3 velocity, double range, BodyBox target, List<BodyBox> allies) {
        if (allies.isEmpty() || !(range > 0)) return false;
        Vec3 at = muzzle, v = velocity;
        double travelled = 0, limit = target == null ? range : range + PAST;
        for (int age = 1; age <= 200; age++) {
            double horizontal = v.horizontalLength();
            double fraction = horizontal > 0 ? Math.min(1, (limit - travelled) / horizontal) : 1;
            Vec3 next = at.add(v.scale(fraction));
            // ProjectileUtil.getToleranceMargin: a new arrow has no extra margin for its first two ticks.
            double margin = Math.max(0f, Math.min(.3f, (age - 2) / 20f));
            double spread = SPREAD * (travelled + horizontal * fraction);
            double enemy = target == null ? Double.POSITIVE_INFINITY : hit(at, next, target, margin);
            for (BodyBox ally : allies) if (hit(at, next, ally, margin + spread) <= Math.min(1, enemy)) return true;
            if (enemy <= 1 || fraction < 1 || (travelled += horizontal) >= limit) return false;
            at = next;
            v = new Vec3(v.x() * Ballistics.ARROW_DRAG, v.y() * Ballistics.ARROW_DRAG - Ballistics.ARROW_GRAVITY, v.z() * Ballistics.ARROW_DRAG);
        }
        return false;
    }

    /** First contact fraction on this movement segment; infinity means no intersection. */
    private static double hit(Vec3 from, Vec3 to, BodyBox b, double margin) {
        double lo = 0, hi = 1;
        double d = to.x() - from.x();
        if (Math.abs(d) < 1e-12) {
            if (from.x() < b.minX() - margin || from.x() > b.maxX() + margin) return Double.POSITIVE_INFINITY;
        } else {
            double a = (b.minX() - margin - from.x()) / d, z = (b.maxX() + margin - from.x()) / d;
            lo = Math.max(lo, Math.min(a, z)); hi = Math.min(hi, Math.max(a, z));
            if (lo > hi) return Double.POSITIVE_INFINITY;
        }
        d = to.y() - from.y();
        if (Math.abs(d) < 1e-12) {
            if (from.y() < b.minY() - margin || from.y() > b.maxY() + margin) return Double.POSITIVE_INFINITY;
        } else {
            double a = (b.minY() - margin - from.y()) / d, z = (b.maxY() + margin - from.y()) / d;
            lo = Math.max(lo, Math.min(a, z)); hi = Math.min(hi, Math.max(a, z));
            if (lo > hi) return Double.POSITIVE_INFINITY;
        }
        d = to.z() - from.z();
        if (Math.abs(d) < 1e-12) {
            if (from.z() < b.minZ() - margin || from.z() > b.maxZ() + margin) return Double.POSITIVE_INFINITY;
        } else {
            double a = (b.minZ() - margin - from.z()) / d, z = (b.maxZ() + margin - from.z()) / d;
            lo = Math.max(lo, Math.min(a, z)); hi = Math.min(hi, Math.max(a, z));
            if (lo > hi) return Double.POSITIVE_INFINITY;
        }
        return lo;
    }
}
