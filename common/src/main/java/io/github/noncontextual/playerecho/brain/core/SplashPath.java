package io.github.noncontextual.playerecho.brain.core;

import static io.github.noncontextual.playerecho.brain.core.Ballistics.BODY_HALF_WIDTH;
import static io.github.noncontextual.playerecho.brain.core.Thrown.POTION;

/** COMPOSE1227 */
public final class SplashPath {
    public record Hit(Vec3 impact, int ticks, double strength, int direct, double pitch, boolean aligned) {
        public Aim look(Snapshot s) {
            return Aim.steady(s.self.eye.add(Ballistics.direction(s.self.yaw, pitch).scale(Ballistics.REACH)));
        }

        public double on(Snapshot.EnemyView e, int age) {
            if (direct >= 0 && direct == e.id) return 1;
            var next = e.pos.add(e.lead().scale(Math.max(0, ticks - age)));
            return Mechanics.splashStrength(impact, next, e.height(), 0);
        }
    }

    private static final int LIMIT = DiveForecast.HORIZON;
    private static final double MISS = Double.POSITIVE_INFINITY;
    private final double[] v = new double[3];
    private long tick = Long.MIN_VALUE;
    private Hit offer;

    // MEND1228 与药水分开缓存。扔出前每拍按飞控实际给的方向和剩余预备时间重算。
    public record Pickup(int ticks, double experience) {}
    private long xpTick = Long.MIN_VALUE;
    private int xpWait, xpWindow;
    private Pickup pickup;

    public static Pickup experience(Snapshot s, int wait, int window) {
        if (!s.self.gliding || !moving(s)) return null;
        var p = s.buff.path;
        if (p.xpTick != s.tick || wait != p.xpWait || window != p.xpWindow) {
            p.xpTick = s.tick;
            p.xpWait = wait;
            p.xpWindow = window;
            p.pickup = null;
            p.trace(s, s.self.pitch, true, 0, 0, 0, Thrown.EXPERIENCE, wait, Math.min(window, LIMIT));
        }
        return p.pickup;
    }

    public static boolean moving(Snapshot s) {
        return !s.self.onGround && !s.self.inWater;
    }

    public static Hit offer(Snapshot s) {
        if (!moving(s)) return null;
        var path = s.buff.path;
        if (path.tick != s.tick) {
            path.tick = s.tick;
            var me = s.self;
            path.offer = path.trace(s, me.pitch, true, 0, 0, 0);
            if (path.offer == null && !me.gliding && me.pitch != 90)
                path.offer = path.trace(s, 90, false, 0, 0, 0);
        }
        return path.offer;
    }

    public static Hit shared(Snapshot s, Aim aim) {
        Hit expected = offer(s);
        if (expected == null || !expected.aligned()) return null;
        var me = s.self;
        if (!me.gliding) return expected;
        var d = aim.at().sub(me.eye);
        double yaw = Angles.signedDiff(Ballistics.yawTo(d.x(), d.z()), me.yaw);
        double pitch = Ballistics.pitchTo(d.x(), d.y(), d.z()) - me.pitch;
        if (Math.abs(yaw) < 1e-6 && Math.abs(pitch) < 1e-6) return expected;
        int turn = Ballistics.turnTicks(s.lift.flightTurnTicks, Math.hypot(yaw, pitch));
        var check = s.buff.path.trace(s, me.pitch, true, yaw, pitch, turn);
        if (check == null || check.strength < expected.strength || check.ticks > expected.ticks) return null;
        for (var e : s.locatedEnemies()) if (check.on(e, 0) > expected.on(e, 0)) return null;
        return check;
    }

    private Hit trace(Snapshot s, double launchPitch, boolean aligned, double turnYaw, double turnPitch, int turnTicks) {
        return trace(s, launchPitch, aligned, turnYaw, turnPitch, turnTicks, POTION, 0, LIMIT);
    }

    private Hit trace(Snapshot s, double launchPitch, boolean aligned, double turnYaw, double turnPitch, int turnTicks,
                      Thrown bottle, int wait, int window) {
        var me = s.self;
        double x = me.pos.x(), y = me.pos.y(), z = me.pos.z();
        double height = me.gliding ? 2 * BODY_HALF_WIDTH : Math.max(0.5, (me.eye.y() - y) / 0.9);
        var look = me.gliding ? Ballistics.direction(me.yaw, me.pitch) : null;
        var landing = s.descend.predictedLanding;
        double floor = landing != null ? landing.y() : s.descend.probed ? s.descend.groundY
                : s.mace.probed ? s.mace.groundY : Double.NaN;
        if (floor > y || s.descend.probed && s.descend.groundWater || s.buff.lavaBelow) floor = Double.NaN;
        var base = landing == null ? me.pos : landing;
        double roof = s.mace.probed && s.mace.headroom < MaceView.HEADROOM_OPEN ? me.eye.y() + s.mace.headroom : MISS;
        v[0] = me.vel.x();
        v[1] = me.vel.y();
        v[2] = me.vel.z();
        for (int i = 0; i < wait; i++) {
            // THRUST1228
            Ballistics.carryFirework(v, look, i, me.fireworkBoostLeft);
            Ballistics.glideStep(v, look);
            x += v[0];
            y += v[1];
            z += v[2];
            if (y <= floor && column(base, x, z)) return null;
        }
        var start = Thrown.release(me.eye);
        var motion = wait == 0 ? me.projectileMotion : new Vec3(v[0], v[1], v[2]);
        var velocity = bottle.launch(motion, me.onGround, me.yaw, launchPitch);
        double X = start.x() + (x - me.pos.x()), Y = start.y() + (y - me.pos.y()), Z = start.z() + (z - me.pos.z());
        double vx = velocity.x(), vy = velocity.y(), vz = velocity.z();
        boolean left = false, landed = false;
        var enemies = s.visibleEnemies();
        var terrain = s.projectileTerrain;
        for (int i = 0; i < window; i++) {
            vx *= bottle.drag();
            vy = (vy - bottle.gravity()) * bottle.drag();
            vz *= bottle.drag();
            if (look != null && !landed) {
                Ballistics.carryFirework(v, look, wait + i, me.fireworkBoostLeft);
                if (i < turnTicks) {
                    double part = (i + 1d) / turnTicks;
                    look = Ballistics.direction(me.yaw + turnYaw * part, me.pitch + turnPitch * part);
                }
                Ballistics.glideStep(v, look);
            }
            double nx = x + v[0], ny = y + v[1], nz = z + v[2];
            if (!landed && ny <= floor && column(base, nx, nz)) {
                if (bottle == Thrown.EXPERIENCE) return null;
                ny = floor;
                landed = true;
            }

            double hit = MISS;
            if (vy < 0 && Y >= floor && Y + vy <= floor) {
                double at = (floor - Y) / vy;
                if (column(base, X + at * vx, Z + at * vz)) hit = at;
            } else if (vy > 0 && Y <= roof && Y + vy >= roof) {
                double at = (roof - Y) / vy;
                if (column(me.pos, X + at * vx, Z + at * vz)) hit = at;
            }
            if (terrain != null) hit = Math.min(hit, Thrown.impact(terrain, X, Y, Z, vx, vy, vz));
            int direct = -1;
            double margin = Thrown.margin(i);
            for (int j = 0; j < enemies.size(); j++) {
                var foe = enemies.get(j);
                var drift = foe.lead();
                double enemy = Contact.enter(X - foe.pos.x() - drift.x() * (wait + i), Y - foe.pos.y() - drift.y() * (wait + i),
                        Z - foe.pos.z() - drift.z() * (wait + i), vx - drift.x(), vy - drift.y(), vz - drift.z(), foe.height(), margin);
                if (enemy < hit) {
                    direct = foe.id;
                    hit = enemy;
                }
            }
            double self = left ? Contact.enter(X - x, Y - y, Z - z, vx - (nx - x), vy - (ny - y), vz - (nz - z), height, margin) : MISS;
            if (self < hit || hit <= 1) {
                double f = Math.min(self, hit);
                var impact = new Vec3(X + f * vx, Y + f * vy, Z + f * vz);
                if (bottle == Thrown.EXPERIENCE) {
                    // 实体碰撞时球向来路偏移。只对自己和法向已知的表面估价。
                    Vec3 normal = self < hit ? new Vec3(-vx, -vy, -vz)
                            : direct >= 0 ? null : Math.abs(impact.y() - floor) < 1e-6 ? new Vec3(0, 1, 0)
                            : Math.abs(impact.y() - roof) < 1e-6 ? new Vec3(0, -1, 0) : null;
                    if (normal != null) pickup = collect(s, impact, normal, nx, ny, nz, look, floor, base, wait, i + 1, window);
                    return null;
                }
                var feet = new Vec3(x + (nx - x) * f, y + (ny - y) * f, z + (nz - z) * f);
                double strength = self < hit ? 1 : Mechanics.splashStrength(impact, feet, height, 0);
                return strength > 0 ? new Hit(impact, i + 1, strength, self < hit ? -1 : direct, launchPitch, aligned) : null;
            }
            double radius = BODY_HALF_WIDTH + Thrown.HALF + 1;
            left |= Math.min(X, X + vx) > x + radius || Math.max(X, X + vx) < x - radius
                    || Math.min(Z, Z + vz) > z + radius || Math.max(Z, Z + vz) < z - radius
                    || Math.min(Y, Y + vy) > y + height + 1 || Math.max(Y, Y + vy) < y - 1 - 2 * Thrown.HALF;
            X += vx;
            Y += vy;
            Z += vz;
            x = nx;
            y = ny;
            z = nz;
            if (landed || look == null) {
                double decay = landed ? DiveForecast.GROUND_DECAY : Ballistics.AIR_DRAG;
                v[0] *= decay;
                v[2] *= decay;
                v[1] = landed ? 0 : me.slowFalling && v[1] <= 0 ? (v[1] - 0.01) * DiveForecast.DRAG_Y : Ballistics.nextFallVy(v[1]);
            }
            if (Y + 2 + 2 * Thrown.HALF < y && vy < v[1] && (landed || me.slowFalling)) break;
        }
        return null;
    }

    // 1.21.11 ExperienceOrb.getExperienceValue，3 + 两个 [0,4]，至多三球。只碰到部分时按随机顺序估计。
    private static final double[] XP = experienceByTouches();

    private static double[] experienceByTouches() {
        double[] xp = new double[4];
        for (int a = 0; a < 5; a++) for (int b = 0; b < 5; b++) {
            int total = 3 + a + b, rest = total, orbs = 0;
            while (rest > 0) {
                rest -= rest >= 7 ? 7 : rest >= 3 ? 3 : 1;
                orbs++;
            }
            for (int i = 1; i < xp.length; i++) xp[i] += total * Math.min(i, orbs) / (25.0 * orbs);
        }
        return xp;
    }

    // ExperienceOrb.tick / Player.aiStep。球宽高 0.5，拾取框水平扩 1、上下扩 0.5，每两拍至多一球。
    // 用平均竖直初速，水、落地后弹跳和其他玩家抢到的球不作承诺。
    private Pickup collect(Snapshot s, Vec3 point, Vec3 normal, double x, double y, double z, Vec3 look,
                           double floor, Vec3 base, int wait, int age, int window) {
        double radius = .25, reach = BODY_HALF_WIDTH + 1 + radius;
        var origin = point.add(normal.scale(radius / Math.max(1e-9, normal.length())));
        double ox = origin.x(), oy = origin.y(), oz = origin.z(), vx = 0, vy = Math.copySign(.2, normal.y()), vz = 0;
        int count = 0, last = 0, ready = s.mend.pickupDelay;
        double eye = (s.self.eye.y() - s.self.pos.y()) / 2;
        for (int k = age + 1; k <= window; k++) {
            Ballistics.carryFirework(v, look, wait + k - 1, s.self.fireworkBoostLeft);
            Ballistics.glideStep(v, look);
            x += v[0];
            y += v[1];
            z += v[2];
            if (y <= floor && column(base, x, z)) break;
            double dx = x - ox, dz = z - oz, dy = y + eye - oy;
            if (wait + k >= ready && Math.abs(dx) < reach && Math.abs(dz) < reach
                    && oy > y - 1 && oy < y + 2 * BODY_HALF_WIDTH + .5) {
                last = wait + k;
                if (++count == XP.length - 1) break;
                ready = last + 2;
            }
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance >= 8) break;
            double pull = 1 - distance / 8;
            pull = .1 * pull * pull / Math.max(1e-9, distance);
            ox += vx += dx * pull;
            oy += vy += dy * pull - .03;
            oz += vz += dz * pull;
            vx *= .98;
            vy *= .98;
            vz *= .98;
            if (oy < floor && column(base, ox, oz)) break;
        }
        return count == 0 ? null : new Pickup(last, XP[count]);
    }

    private static boolean column(Vec3 at, double x, double z) {
        return Math.floor(at.x()) == Math.floor(x) && Math.floor(at.z()) == Math.floor(z);
    }

}
