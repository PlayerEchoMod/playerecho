package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Thrown;
import io.github.noncontextual.playerecho.brain.core.Thrown.Intercept;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 珍珠风弹的解（WIND1218）：两发都继承人那一 tick 的速度，所以站着、下落、滑翔用同一套——珍珠按实际飞出去的轨迹算，风弹朝它将要到的地方扔。
 * 同一 tick 里珍珠先动、再碰还没动的风弹；撞上时人到珍珠上一步的位置，速度不变。
 */
final class PearlWindAim {
    /** 碰撞半宽，按 260 次实扔取的保守值；每步角度散布的标准差（格） */
    static final double HALF = 0.3, SPREAD = 0.01055;
    private static final int LAST = 45;

    private static final Thrown.AirPath WIND = new Thrown.AirPath(Thrown.WIND, LAST);

    /** 选中的扔法：珍珠朝向、隔几 tick 扔风弹、值多少、撞上且落得到人的概率、比对手高多少、从扔珍珠到砸下来几 tick */
    record Plan(double yaw, double pitch, int gap, double score, double sure, double height, int ticks, Intercept meet) {}

    private PearlWindAim() {}

    // CHAIN1223
    static int preparation(Snapshot s, Plan p) {
        double error = MaceKit.aimError(s, p.yaw(), p.pitch());
        return TravelGlide.turn(s.lift.flightTurnTicks, 1, error);
    }

    static int liftTicks(Snapshot s, Plan p) {
        return preparation(s, p) + p.meet().tick();
    }

    /** 扔出去的初速；着地时不继承竖直速度 */
    static Vec3 launch(Snapshot s, double yaw, double pitch) {
        return Thrown.PEARL.launch(s.self.projectileMotion, s.self.onGround, yaw, pitch);
    }

    static Vec3 motion(Snapshot s) {
        Vec3 m = s.self.projectileMotion;
        return s.self.onGround ? new Vec3(m.x(), 0, m.z()) : m;
    }

    static Intercept meet(Vec3 from, Vec3 speed, int gap, Vec3 eye, Vec3 vel) {
        return Ballistics.PEARL_AIR.intercept(from, speed, WIND, eye, vel, gap, LAST, HALF / 2);
    }

    /** 珍珠飞了 pearl tick、风弹飞了 wind tick、风弹偏 off 度时撞上的概率 */
    private static double hit(int pearl, int wind, double off) {
        double sd = SPREAD * Math.hypot(pearl, wind) * Math.sqrt(2), slip = Ballistics.WIND_SPEED * wind * Math.toRadians(off);
        return Math.max(0, (erf((HALF - slip) / sd) + erf((HALF + slip) / sd)) / 2 * erf(HALF / sd));
    }

    /** 第 gap tick 按差 off 度的视角扔，撞上的概率 */
    static double hit(Intercept m, int gap, double off) {
        return m == null ? 0 : hit(m.tick(), m.tick() - gap - 1, off);
    }

    private static double erf(double x) {
        if (x < 0) return -erf(-x);
        double t = 1 / (1 + 0.47047 * x);
        return 1 - t * (0.3480242 + t * (-0.0958798 + t * 0.7478556)) * Math.exp(-x * x);
    }

    /** 各角度、各间隔里「撞上的概率 × 落得到人 × 砸多重 ÷ 用多久」最高的；没有能用的返回 null */
    /** 为什么没有能用的（日志） */
    static String why(Snapshot s, Snapshot.EnemyView e) {
        if (s.self.usingItem) return "using";
        if (!PearlLift.stocked(s)) return "stock pearl=" + s.mace.pearl + " wind=" + s.mace.wind + " cd=" + s.self.itemCooldowns + " own=" + s.self.ownPearls + " head=" + s.mace.headroom;
        if (e == null) return "noTarget";
        if (!e.visible) return "unseen";
        return best(s, e) == null ? "noPlan" : "ok";
    }

    // SPAR12
    static double control(HabitView h) {
        int tier = Proficiency.optionTier(h, MaceAir.Lift.PEARL.key);
        return Math.max(ContentRegistry.get().skill("mace").tier(Integer.toString(tier)).need("pearlThrow.angledControl"),
                Math.clamp(h.required("pearlWind.angled"), 0, 1));
    }

    /** angledControl 是抬离竖直这么多度时的准头 */
    static final double TILTED = 40;

    static double angleFactor(double pitch, double control) {
        double tilt = Math.min(1, (90 + pitch) / TILTED);
        return tilt == 0 ? 1 : control / (control + (1 - control) * tilt * tilt);
    }

    static Plan best(Snapshot s, Snapshot.EnemyView e) {
        return best(s, e, 1);
    }

    static Plan best(Snapshot s, Snapshot.EnemyView e, double control) {
        return best(s, e, control, 1, 5);
    }

    static Plan best(Snapshot s, Snapshot.EnemyView e, double control, int soonest, int latest) {
        Vec3 goal = e == null ? s.self.pos : e.pos;
        double yaw = e == null ? s.self.yaw : Ballistics.yawTo(goal.x() - s.self.pos.x(), goal.z() - s.self.pos.z());
        Plan best = null;
        // 人在往前走时，正上方的解水平朝向会来回翻，头跟不住
        int steep = Math.hypot(motion(s).x(), motion(s).z()) > 0.3 ? -80 : -90;
        Vec3 from = Thrown.release(s.self.eye);
        for (int pitch = steep; pitch <= -30; pitch += 5) {
            var path = new WindRelease(s, yaw, pitch);
            Vec3 speed = launch(s, yaw, pitch);
            for (int gap = soonest; gap <= latest; gap++) {
                path.until(gap);
                Plan p = weigh(s, e, yaw, pitch, gap, control, path, from, speed);
                if (p != null && (best == null || p.score > best.score)) best = p;
            }
        }
        return best;
    }

    static Plan weigh(Snapshot s, Snapshot.EnemyView e, double yaw, double pitch, int gap, double control) {
        var path = new WindRelease(s, yaw, pitch);
        path.until(gap);
        return weigh(s, e, yaw, pitch, gap, control, path, Thrown.release(s.self.eye), launch(s, yaw, pitch));
    }

    private static Plan weigh(Snapshot s, Snapshot.EnemyView e, double yaw, double pitch, int gap, double control,
                              WindRelease path, Vec3 from, Vec3 speed) {
        Intercept m = meet(from, speed, gap, path.eye, path.inherited);
        if (m == null) return null;
        var vel = path.arrivalMotion(m, m.tick(), true);
        if (vel == null) return null;
        double up = m.beforeImpact().y() - s.self.pos.y();
        if (s.mace.headroom < Math.min(25, up + 2)) return null;
        double land = 1, height = up;
        int fall = 10;
        if (e != null) {
            LiftReach.Drop p = LiftReach.drop(s, e, m.beforeImpact(), vel, m.tick());
            height = p.descent();
            if (height <= Ballistics.SMASH_MIN_FALL) return null;
            fall = p.fall();
            land = p.sure();
            if (e != s.target() && e.pearlFlight != null) {
                long left = e.pearlFlight.arrival() - s.tick;
                double miss = Vec3.horizontalDistance(m.beforeImpact(), e.pos);
                double off = Math.max(0, left - m.tick() - fall) + Math.max(0, m.tick() - left);
                land *= Ballistics.REACH / (Ballistics.REACH + miss) * (m.tick() + fall) / (m.tick() + fall + off);
            }
        }
        double smash = s.mace.smash(e, height);
        // 珍珠出手那一 tick 头还朝着珍珠，下一 tick 才开始转
        double turn = Angles.between(yaw, pitch, m.yaw(), m.pitch());
        double hit = hit(m, gap, Ballistics.turnLeft(s.lift.turnLeft, turn, gap - 1)) * angleFactor(pitch, control);
        int ticks = m.tick() + fall;
        double score = hit * land * smash * NeedValue.H / ticks;
        return score <= 0 ? null : new Plan(yaw, pitch, gap, score, hit * land, height, ticks, m);
    }

    // THRUST1228
    static final class WindRelease {
        private final Snapshot s;
        private final Vec3 look;
        private final double[] glide;
        private int moved;
        Vec3 eye, inherited;

        WindRelease(Snapshot s, double yaw, double pitch) {
            this.s = s;
            eye = s.self.eye;
            inherited = motion(s);
            look = s.self.gliding ? Ballistics.direction(yaw, pitch) : null;
            Vec3 v = s.self.vel;
            glide = look == null ? null : new double[]{v.x(), v.y(), v.z()};
        }

        void until(int tick) {
            while (moved < tick) {
                moved++;
                if (glide != null) {
                    Ballistics.glideStep(glide, look);
                    inherited = new Vec3(glide[0], glide[1], glide[2]);
                    eye = eye.add(inherited);
                    Ballistics.carryFirework(glide, look, moved, s.self.fireworkBoostLeft);
                } else {
                    eye = eye.add(inherited);
                    inherited = s.self.onGround ? inherited.scale(DiveForecast.GROUND_DECAY)
                            : new Vec3(inherited.x() * DiveForecast.DRAG_XZ, Ballistics.nextFallVy(inherited.y()),
                                    inherited.z() * DiveForecast.DRAG_XZ);
                }
            }
        }

        Vec3 arrivalMotion(Intercept hit, int total, boolean preparing) {
            int ticks = total - moved;
            if (s.self.onGround) return inherited.scale(Math.pow(DiveForecast.GROUND_DECAY, ticks));
            double room = s.mace.height(s.self.pos.y());
            double eyeY = eye.y(), floor = s.self.eye.y() - room;
            boolean check = preparing && s.self.fallDistance + room > 10;
            if (glide != null) {
                var v = glide.clone();
                Vec3 aim = Ballistics.direction(hit.yaw(), hit.pitch());
                for (int tick = moved + 1; tick <= total; tick++) {
                    Ballistics.glideStep(v, aim);
                    eyeY += v[1];
                    if (check && eyeY <= floor) return null;
                    Ballistics.carryFirework(v, aim, tick, s.self.fireworkBoostLeft);
                }
                return new Vec3(v[0], v[1], v[2]);
            }
            double vy = inherited.y(), carry = 1;
            for (int i = 0; i < ticks; i++) {
                eyeY += vy;
                if (check && eyeY <= floor) return null;
                vy = Ballistics.nextFallVy(vy);
                carry *= DiveForecast.DRAG_XZ;
            }
            return new Vec3(inherited.x() * carry, vy, inherited.z() * carry);
        }
    }
}
