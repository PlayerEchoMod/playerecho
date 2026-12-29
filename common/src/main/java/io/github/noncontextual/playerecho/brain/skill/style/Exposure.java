package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/** WINDOW1227 */
final class Exposure {
    private Exposure() {}

    static final int LOOKAHEAD = 8;

    static Vec3 glide(Snapshot s, double yaw, double pitch, int boost) {
        return glide(s, yaw, pitch, 1, boost, LOOKAHEAD, new double[3]);
    }

    /** 前 turn tick 从现在的视角匀速转过去；身上那枚推到第 boost tick，新点击到第 fire + 1 tick 末才开始推。v 收下最后的速度 */
    static Vec3 glide(Snapshot s, double yaw, double pitch, int turn, int boost, int fire, double[] v) {
        var me = s.self;
        if (me.glideStalled) return Vec3.ZERO;
        var to = Ballistics.direction(yaw, pitch);
        v[0] = me.vel.x();
        v[1] = me.vel.y();
        v[2] = me.vel.z();
        double x = 0, y = 0, z = 0;
        for (int i = 0; i < LOOKAHEAD; i++) {
            var look = i + 1 >= turn ? to : turning(me, yaw, pitch, (i + 1.0) / turn);
            Ballistics.glideStep(v, look);
            x += v[0];
            y += v[1];
            z += v[2];
            if (i < boost || i >= fire) Ballistics.fireworkStep(v, look);
        }
        return new Vec3(x / LOOKAHEAD, y / LOOKAHEAD, z / LOOKAHEAD);
    }

    static Vec3 turning(Snapshot.SelfView me, double yaw, double pitch, double done) {
        return Ballistics.direction(me.yaw + Angles.wrap(yaw - me.yaw) * done, me.pitch + (pitch - me.pitch) * done);
    }

    static double hurt(Snapshot s, Snapshot.EnemyView e, Vec3 motion, double delay, double until, Snapshot.Armor change) {
        return hurt(s, e, motion, delay, until, change, 0);
    }

    static double hurt(Snapshot s, Snapshot.EnemyView e, Vec3 motion, double delay, double until, Snapshot.Armor change, int equipAt) {
        if (until <= 0) return 0;
        double first = NeedValue.arrival(e);
        double rate = e.blowAgainst(s.self, change) * NeedValue.hitRate(e);
        double open = Math.max(0, Math.min(delay, until) - first);
        double before = Math.min(open, Math.max(0, equipAt - first));
        double adjustment = before > 0 ? before * (NeedValue.contactRate(s, e) - rate) : 0;
        if (until <= delay) return open * rate + adjustment;
        if (!e.visible || motion.lengthSqr() <= 1e-6 && e.lead().lengthSqr() <= 1e-6)
            return rate * Math.max(0, until - first) + adjustment;
        double dt = Math.min(LOOKAHEAD, until - delay);
        var foe = e.lead();
        var me = s.self.pos;
        double x = e.pos.x() - me.x() + foe.x() * delay;
        double eye = e.eye.y() - e.pos.y();
        double y = e.pos.y() - me.y() + foe.y() * delay + (eye > 0 ? eye : DiveForecast.EYE);
        double z = e.pos.z() - me.z() + foe.z() * delay;
        double a = foe.x() - motion.x(), b = foe.y() - motion.y(), c = foe.z() - motion.z();
        double d2 = x * x + y * y + z * z, v2 = a * a + b * b + c * c, dot = x * a + y * b + z * c;
        if (NeedValue.ranged(e)) {
            double lag = Math.min(dt, Snapshot.EnemyView.CLIENT_LAG);
            double side = Math.sqrt(Math.max(0, v2 - dot * dot / Math.max(1e-9, d2)));
            double width = 2 * Ballistics.BODY_HALF_WIDTH;
            double miss = e.visible ? lag * Math.max(0, 1 - width / Math.max(width, side * lag)) : 0;
            return rate * (until - miss) + adjustment;
        }
        double height = s.self.gliding || delay > 0 ? 2 * Ballistics.BODY_HALF_WIDTH
                : s.self.eye.y() > me.y() ? (s.self.eye.y() - me.y()) / .9 : DiveForecast.HEIGHT;
        return adjustment + rate * (open + contact(x, y, z, a, b, c, height, e.minReach(), e.maxReach(), until - delay));
    }

    /** 第 from tick 在 at、照 motion 接着飞，到 until 为止还会挨他多少 */
    static double later(Snapshot s, Snapshot.EnemyView e, Vec3 at, Vec3 motion, double from, double until, Snapshot.Armor change) {
        return later(s, e, at, motion, from, until, change, DiveForecast.GLIDE_HEIGHT);
    }

    static double later(Snapshot s, Snapshot.EnemyView e, Vec3 at, Vec3 motion, double from, double until, Snapshot.Armor change, double height) {
        if (until <= from) return 0;
        double rate = e.blowAgainst(s.self, change) * NeedValue.hitRate(e);
        if (NeedValue.ranged(e)) return rate * (until - from);
        var foe = e.visible ? e.lead() : Vec3.ZERO;
        double eye = e.eye.y() - e.pos.y();
        return rate * contact(e.pos.x() + foe.x() * from - at.x(), e.pos.y() + foe.y() * from - at.y() + (eye > 0 ? eye : DiveForecast.EYE),
                e.pos.z() + foe.z() * from - at.z(), foe.x() - motion.x(), foe.y() - motion.y(), foe.z() - motion.z(),
                height, e.minReach(), e.maxReach(), until - from);
    }

    static double attacks(Snapshot s, Snapshot.EnemyView t, double until) {
        return attacks(t, s.self.eye, s.self.vel, 0, until);
    }

    static double attacks(Snapshot.EnemyView t, Vec3 eye, Vec3 me, double from, double until) {
        if (until <= from) return 0;
        var foe = t.lead();
        return contact(eye.x() - t.pos.x() - foe.x() * from, eye.y() - t.pos.y() - foe.y() * from, eye.z() - t.pos.z() - foe.z() * from,
                me.x() - foe.x(), me.y() - foe.y(), me.z() - foe.z(),
                t.gliding ? DiveForecast.GLIDE_HEIGHT : t.height(), 0, SwitchCost.REACH, until - from);
    }

    // WINDOW1227
    private static double contact(double x, double y, double z, double a, double b, double c,
                                  double height, double min, double max, double until) {
        double dt = Math.min(LOOKAHEAD, until);
        if (b < 0) { b = -b; y = height - y; }
        double low = b == 0 ? (y < 0 ? dt : 0) : Math.clamp(-y / b, 0, dt);
        double high = b == 0 ? (y > height ? 0 : dt) : Math.clamp((height - y) / b, 0, dt);
        double d2 = x * x + z * z, v2 = a * a + c * c, dot = x * a + z * c;
        double radius = max + Ballistics.BODY_HALF_WIDTH;
        double time = inside(d2, v2, dot, radius, low, high);
        if (low > 0) time += cap(d2, v2, dot, y, b, radius, max, 0, low);
        if (high < dt) time += cap(d2, v2, dot, y - height, b, radius, max, high, dt);
        double centre = y - .5 * height;
        double inner = min > 0 ? min - Math.hypot(.5 * height, 2 * Ballistics.BODY_HALF_WIDTH) : 0;
        if (inner > 0) time -= inside(d2 + centre * centre, v2 + b * b, dot + centre * b, inner, 0, dt);
        if (until > dt) {
            double dx = x + dt * a, dy = y + dt * b, dz = z + dt * c;
            double end = Math.sqrt(DiveForecast.distanceSquared(dx, dy, dz, 0, 0, 0, height, 0));
            double gap = Math.max(0, end - max);
            if (inner > 0) gap = Math.max(gap, inner - Math.sqrt(dx * dx + dz * dz + (dy - .5 * height) * (dy - .5 * height)));
            double vertical = dy - Math.clamp(dy, 0, height);
            double chase = Math.max(NeedValue.CLOSE_SPEED, -(dx * a + dz * c + vertical * b) / Math.max(1e-9, end));
            time += Math.max(0, until - dt - gap / chase);
        }
        return Math.clamp(time, 0, until);
    }

    private static double cap(double d2, double v2, double dot, double y, double b,
                              double radius, double reach, double from, double dt) {
        double scale = radius / reach;
        y *= scale;
        b *= scale;
        return inside(d2 + y * y, v2 + b * b, dot + y * b, radius, from, dt);
    }

    private static double inside(double d2, double v2, double dot, double radius, double from, double dt) {
        if (radius <= 0 || dt <= from) return 0;
        double residual = d2 - radius * radius;
        if (v2 < 1e-9) return residual <= 0 ? dt - from : 0;
        double disc = dot * dot - v2 * residual;
        if (disc <= 0) return 0;
        double root = Math.sqrt(disc);
        return Math.max(0, Math.min(dt, (-dot + root) / v2) - Math.max(from, (-dot - root) / v2));
    }
}
