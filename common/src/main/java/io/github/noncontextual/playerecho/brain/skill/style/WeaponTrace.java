package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.VolleyRisk;
import io.github.noncontextual.playerecho.brain.core.*;

/** COMPOSE1227 */
public final class WeaponTrace {
    private final double[] motion = new double[3], other = new double[3];
    private Snapshot.SelfView me;
    private Vec3 look, gaze;
    private double x, z, myY, foeY, height, floor, ground;
    private boolean grounded, falling;

    boolean begin(Snapshot s, Vec3 direction, Snapshot.EnemyView t, Snapshot.ThreatView v) {
        return begin(s, direction, t, v, s.mace.velocity, false);
    }

    private boolean begin(Snapshot s, Vec3 direction, Snapshot.EnemyView t, Snapshot.ThreatView v, Vec3 speed, boolean arrow) {
        me = s.self;
        look = direction;
        grounded = t == null ? v.onGround : t.onGround;
        boolean gliding = t == null ? v.gliding : t.gliding;
        falling = !gliding && (t == null ? !v.riding : !t.riding && !t.wet);
        Vec3 feet = t == null ? v.pos : t.pos;
        Vec3 velocity = t == null ? MaceWatch.velocity(v) : t.lead();
        if (t == null && velocity.lengthSqr() > MaceWatch.TELEPORT * MaceWatch.TELEPORT) return false;
        height = gliding ? 2 * Ballistics.BODY_HALF_WIDTH : t == null ? v.eyeHeight / .9 : t.height();
        double age = t == null ? Math.clamp(s.tick - v.frame, 0, DiveForecast.HORIZON)
                : arrow ? t.viewDelay : t.displayDelay();
        x = me.eye.x() - feet.x() - age * velocity.x();
        z = me.eye.z() - feet.z() - age * velocity.z();
        myY = me.eye.y();
        foeY = feet.y() + age * velocity.y();
        floor = DiveForecast.support(s) + me.eye.y() - me.pos.y();
        ground = DiveForecast.floor(s, t == null ? v.id : t.id, feet);
        setMotion(speed);
        other[0] = velocity.x();
        other[1] = grounded ? 0 : velocity.y();
        other[2] = velocity.z();
        gaze = gliding ? Ballistics.direction(t == null ? v.yaw : t.headYaw, t == null ? v.pitch : t.pitch) : null;
        return true;
    }

    private void setMotion(Vec3 speed) {
        motion[0] = speed.x();
        motion[1] = me.onGround ? 0 : speed.y();
        motion[2] = speed.z();
    }

    private double along(double[] v) {
        return v[0] * look.x() + v[1] * look.y() + v[2] * look.z();
    }

    double forward() { return along(motion); }
    double approaching() { return -along(other); }

    boolean guarded(Snapshot s, Snapshot.EnemyView t, int tick) {
        return ShieldFront.guarded(s, t, tick, x, z);
    }

    double contactDistance(WeaponProfile p, int tick) {
        return p.contactDistance(x, myY - foeY, z, look, height,
                tick == 0 ? WeaponProfile.forward(me.projectileMotion, look) : forward());
    }

    boolean advance(int tick) {
        if (me.gliding) {
            // THRUST1228
            if (tick == 0) setMotion(me.vel);
            Ballistics.carryFirework(motion, look, tick, me.fireworkBoostLeft);
            Ballistics.glideStep(motion, look);
        }
        x += motion[0];
        z += motion[2];
        myY += motion[1];
        advanceTarget();
        if (!me.onGround && myY <= floor) return false;
        if (!me.onGround && !me.gliding && !me.inWater) motion[1] = Ballistics.nextFallVy(motion[1]);
        return true;
    }

    private void advanceTarget() {
        if (gaze != null) Ballistics.glideStep(other, gaze);
        x -= other[0];
        z -= other[2];
        foeY += other[1];
        if (!grounded && falling) {
            if (foeY <= ground) {
                foeY = ground;
                grounded = true;
                other[1] = 0;
            } else other[1] = Ballistics.nextFallVy(other[1]);
        }
    }

    public enum Projectile {
        ARROW(Ballistics.ARROW_SPEED, true), TRIDENT(Ballistics.TRIDENT_THROW_SPEED, true),
        BOLT(Ballistics.CROSSBOW_ARROW_SPEED, false),
        ROCKET(VolleyRisk.SPEED, VolleyRisk.EYE_DROP, 1, 0, false);

        public static final int COUNT = values().length;
        private final double speed, eyeDrop, drag, gravity;
        private final boolean inherit;

        Projectile(double speed, boolean inherit) {
            this(speed, Ballistics.ARROW_EYE_DROP, Ballistics.ARROW_DRAG, Ballistics.ARROW_GRAVITY, inherit);
        }

        Projectile(double speed, double eyeDrop, double drag, double gravity, boolean inherit) {
            this.speed = speed;
            this.eyeDrop = eyeDrop;
            this.drag = drag;
            this.gravity = gravity;
            this.inherit = inherit;
        }

        public double speed() { return speed; }
    }

    public double impact(Snapshot s, int release, Projectile shot) {
        var t = s.target();
        if (release >= AttackUtility.HORIZON || t == null || !t.visible || t.allyInCrosshair) return Double.POSITIVE_INFINITY;
        var direction = Ballistics.direction(s.self.yaw, s.self.pitch);
        if (!begin(s, direction, t, null, s.self.vel, s.host.shots != null && shot != Projectile.TRIDENT)) return Double.POSITIVE_INFINITY;
        double sx = me.eye.x(), sz = me.eye.z();
        for (int i = 0; i < release; i++) {
            if (!advance(i)) return Double.POSITIVE_INFINITY;
            sx += motion[0];
            sz += motion[2];
        }
        myY -= shot.eyeDrop;
        double vx = direction.x() * shot.speed, vy = direction.y() * shot.speed, vz = direction.z() * shot.speed;
        if (shot.inherit) {
            vx += release == 0 ? me.projectileMotion.x() : motion[0];
            vy += release == 0 && !me.onGround ? me.projectileMotion.y() : motion[1];
            vz += release == 0 ? me.projectileMotion.z() : motion[2];
        }
        double sy = myY, launchX = vx, launchY = vy, launchZ = vz;
        for (int i = release; i < AttackUtility.HORIZON; i++) {
            double a = x, b = myY - foeY, c = z;
            x += vx;
            z += vz;
            myY += vy;
            advanceTarget();
            double hit = Contact.enter(a, b, c, x - a, myY - foeY - b, z - c, height, Thrown.margin(i - release));
            if (hit <= 1) {
                if (s.projectileTerrain != null && blocked(s.projectileTerrain, shot, sx, sy, sz,
                        launchX, launchY, launchZ, i - release, hit)) return Double.POSITIVE_INFINITY;
                return i + hit;
            }
            vx *= shot.drag;
            vy = vy * shot.drag - shot.gravity;
            vz *= shot.drag;
        }
        return Double.POSITIVE_INFINITY;
    }

    private static boolean blocked(Thrown.Terrain terrain, Projectile shot, double x, double y, double z,
                                   double vx, double vy, double vz, int steps, double hit) {
        for (int i = 0; i <= steps; i++) {
            if (Thrown.impact(terrain, x, y, z, vx, vy, vz) <= (i < steps ? 1 : hit)) return true;
            x += vx;
            y += vy;
            z += vz;
            vx *= shot.drag;
            vy = vy * shot.drag - shot.gravity;
            vz *= shot.drag;
        }
        return false;
    }
}
