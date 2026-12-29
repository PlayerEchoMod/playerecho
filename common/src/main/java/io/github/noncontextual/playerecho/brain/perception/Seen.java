package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

/** Each observer has its own FOV and optional F5 camera view. LosCache checks detectability before even a cached ray. */
public final class Seen {
    public static final int TARGET_TTL = 4, SCAN_TTL = 10;
    /** Vanilla F5 camera offset in blocks (clipped by entity LOS in Visibility.body, so walls are never seen through). */
    public static final double F5_OFFSET = 4.0;

    public enum Camera {
        FIRST, THIRD_BACK, THIRD_FRONT;

        /** 会切 F5 看身后：内部档 ≥ 2（T3 以上） */
        public static boolean allowed(HabitView h) {
            return h.num("tier.base", 2) >= 2;
        }

        /** REAL1225 §2 */
        public static boolean glances(HabitView h, long now, int id) {
            double t = h.num("tier.base", 2);
            if (t >= 2) return true;
            int every = (int) Math.round(h.required("glance.every") * (3 - t) / 2) + Math.floorMod(id, 7) - 3;
            return Math.floorMod(now + id, every) < h.required("glance.hold");
        }

        /** 切换相机只能参考上一帧亲眼看见的目标。 */
        public static boolean aerial(Snapshot.EnemyView previous, boolean lift) {
            return previous != null && previous.visible && (previous.dy > 3.0 || lift && (previous.dy > 1.5 || !previous.onGround));
        }

        public static Camera choose(boolean allowF5, boolean retreatingOrEating, boolean aerial) {
            if (!allowF5) return FIRST;
            if (retreatingOrEating) return THIRD_FRONT;
            if (aerial) return THIRD_BACK;
            return FIRST;
        }
    }

    private final double horizontal, vertical;
    private Camera camera = Camera.FIRST;

    public Seen(double horizontal, double vertical) {
        this.horizontal = horizontal;
        this.vertical = vertical;
    }

    public double horizontal() { return horizontal; }
    public double vertical() { return vertical; }
    public Camera camera() { return camera; }
    public void camera(Camera mode) { this.camera = mode == null ? Camera.FIRST : mode; }

    public boolean of(LivingEntity observer, LivingEntity target) {
        return of(observer, target, TARGET_TTL, true);
    }

    public boolean of(LivingEntity observer, LivingEntity target, int ttl, boolean priority) {
        return target != null && inCone(observer, target) && Visibility.body(observer, target, ttl, priority);
    }

    public boolean inCone(LivingEntity observer, LivingEntity target) {
        var eye = observer.getEyePosition();
        float yaw = camera == Camera.FIRST ? observer.getYRot() : observer.getYHeadRot();
        return inCone(new Vec3(eye.x, eye.y, eye.z), yaw, observer.getXRot(), target.getBoundingBox());
    }

    public boolean inCone(LivingEntity observer, net.minecraft.world.phys.Vec3 at) {
        if (camera == Camera.FIRST) return Visibility.onScreen(observer, at, horizontal, vertical);
        var eye = observer.getEyePosition();
        Vec3 point = new Vec3(at.x, at.y, at.z);
        return inCone(new Vec3(eye.x, eye.y, eye.z), observer.getYHeadRot(), observer.getXRot(), point, point);
    }

    public boolean inCone(WorldTape.Frame a, WorldTape.Frame b) {
        float yaw = camera == Camera.FIRST ? a.yaw : a.headYaw;
        return inCone(new Vec3(a.x, a.y + a.eyeHeight, a.z), yaw, a.pitch, b.bounds);
    }

    private boolean inCone(Vec3 eye, float yaw, float pitch, AABB box) {
        return inCone(eye, yaw, pitch, new Vec3(box.minX, box.minY, box.minZ), new Vec3(box.maxX, box.maxY, box.maxZ));
    }

    private boolean inCone(Vec3 eye, float yaw, float pitch, Vec3 min, Vec3 max) {
        if (camera != Camera.FIRST) {
            boolean front = camera == Camera.THIRD_FRONT;
            eye = eye.add(Ballistics.direction(yaw, pitch).scale(front ? F5_OFFSET : -F5_OFFSET));
            if (front) {
                yaw += 180;
                pitch = -pitch;
            }
        }
        return Notice.onScreenBox(eye, yaw, pitch, min, max, horizontal, vertical);
    }
}
