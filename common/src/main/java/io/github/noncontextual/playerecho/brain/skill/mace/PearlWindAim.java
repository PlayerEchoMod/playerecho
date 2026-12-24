package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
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

    /** 风弹的朝向；从扔珍珠算起第几 tick 撞上、人会到哪 */
    record Meet(double yaw, double pitch, int tick, Vec3 at) {}

    /** 选中的扔法：珍珠朝向、隔几 tick 扔风弹、值多少、撞上且落得到人的概率、比对手高多少、从扔珍珠到砸下来几 tick */
    record Plan(double yaw, double pitch, int gap, double score, double sure, double height, int ticks, Meet meet) {}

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
        return Ballistics.direction(yaw, pitch).scale(Ballistics.PEARL_SPEED).add(motion(s));
    }

    static Vec3 motion(Snapshot s) {
        Vec3 m = s.self.projectileMotion;
        return s.self.onGround ? new Vec3(m.x(), 0, m.z()) : m;
    }

    // MC1223
    static Vec3 refine(Vec3 from, Vec3 speed, Vec3 seen, int age) {
        if (seen == null || age <= 0 || age > 12) return speed;
        Vec3 expected = from, velocity = speed;
        double gain = 0;
        for (int i = 0; i < age; i++) {
            velocity = step(velocity);
            expected = expected.add(velocity);
            gain = (gain + 1) * Ballistics.PEARL_DRAG;
        }
        Vec3 correction = seen.sub(expected).scale(1 / gain);
        double residual = seen.sub(expected).length();
        if (residual >= velocity.length() / 2) return speed;
        return speed.add(correction);
    }

    private static Vec3 step(Vec3 v) {
        return new Vec3(v.x() * Ballistics.PEARL_DRAG, Ballistics.nextPearlVy(v.y()), v.z() * Ballistics.PEARL_DRAG);
    }

    static Vec3 origin(Vec3 eye) {
        return eye.sub(new Vec3(0, Ballistics.PEARL_EYE_DROP, 0));
    }

    /** 珍珠扔出后第 gap tick、人在 eye、速度 vel 时扔风弹该朝哪；撞不上返回 null */
    static Meet meet(Vec3 from, Vec3 speed, int gap, Vec3 eye, Vec3 vel) {
        Vec3 p = from, v = speed;
        for (int t = 1; t <= LAST; t++) {
            v = step(v);
            Vec3 n = p.add(v);
            int m = t - gap - 1;
            if (m > 0) {
                Vec3 base = eye.add(vel.scale(m));
                double a = p.sub(base).length() - Ballistics.WIND_SPEED * m, b = n.sub(base).length() - Ballistics.WIND_SPEED * m;
                if (a <= 0 && b >= 0 || a >= 0 && b <= 0 || Math.abs(b) < HALF / 2) {
                    double f = Math.abs(a - b) < 1e-9 ? 1 : Math.max(0, Math.min(1, a / (a - b)));
                    Vec3 contact = p.add(v.scale(f));
                    Vec3 d = contact.sub(base);
                    return new Meet(Ballistics.yawTo(d.x(), d.z()), Ballistics.pitchTo(d.x(), d.y(), d.z()), t, contact);
                }
            }
            p = n;
        }
        return null;
    }

    /** 出手时视角通常还差这么多度 */
    static final double AIM_TOL = 0.5;

    /** 珍珠飞了 pearl tick、风弹飞了 wind tick、风弹偏 off 度时撞上的概率 */
    private static double hit(int pearl, int wind, double off) {
        double sd = SPREAD * Math.hypot(pearl, wind) * Math.sqrt(2), slip = Ballistics.WIND_SPEED * wind * Math.toRadians(off);
        return Math.max(0, (erf((HALF - slip) / sd) + erf((HALF + slip) / sd)) / 2 * erf(HALF / sd));
    }

    /** 第 gap tick 按差 off 度的视角扔，撞上的概率 */
    static double hit(Meet m, int gap, double off) {
        return m == null ? 0 : hit(m.tick, m.tick - gap - 1, off);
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
        if (!PearlLift.stocked(s, true)) return "stock pearl=" + s.mace.pearl + " wind=" + s.mace.wind + " cd=" + s.self.itemCooldowns + " own=" + s.self.ownPearls + " head=" + s.mace.headroom;
        if (e == null) return "noTarget";
        if (!e.visible) return "unseen";
        return best(s, e) == null ? "noPlan" : "ok";
    }

    // SPAR12
    static double control(HabitView h) {
        int tier = Proficiency.optionTier(h, MaceAir.Lift.PEARL_ANGLED.key);
        return ContentRegistry.get().skill("mace").tier(Integer.toString(tier)).need("pearlThrow.angledControl");
    }

    static double angleFactor(double pitch, double control) {
        double tilt = Math.min(1, Math.abs(90 + pitch) / (90 + PearlLift.ANGLED_PITCH));
        return tilt == 0 ? 1 : control / (control + (1 - control) * tilt * tilt);
    }

    static Plan best(Snapshot s, Snapshot.EnemyView e) {
        return best(s, e, 1);
    }

    static Plan best(Snapshot s, Snapshot.EnemyView e, double control) {
        Vec3 goal = e == null ? s.self.pos : e.pos;
        double yaw = e == null ? s.self.yaw : Ballistics.yawTo(goal.x() - s.self.pos.x(), goal.z() - s.self.pos.z());
        Plan best = null;
        // 人在往前走时，正上方的解水平朝向会来回翻，头跟不住
        int steep = Math.hypot(motion(s).x(), motion(s).z()) > 0.3 ? -80 : -90;
        for (int pitch = steep; pitch <= -30; pitch += 5)
            for (int gap = 1; gap <= 5; gap++) {
                Plan p = weigh(s, e, yaw, pitch, gap, control);
                if (p != null && (best == null || p.score > best.score)) best = p;
            }
        return best;
    }

    static Plan weigh(Snapshot s, Snapshot.EnemyView e, double yaw, double pitch, int gap, double control) {
        Vec3 eye = s.self.eye, vel = motion(s);
        Vec3 from = origin(eye), speed = launch(s, yaw, pitch);
        for (int i = 0; i < gap; i++) {
            eye = eye.add(vel);
            vel = after(s, vel, yaw, pitch);
        }
        Meet m = meet(from, speed, gap, eye, vel);
        if (m == null) return null;
        for (int i = gap; i < m.tick; i++) {
            eye = eye.add(vel);
            vel = after(s, vel, yaw, pitch);
            // 会先摔一下的不扔
            if (!s.self.onGround && s.self.fallDistance + s.mace.height(s.self.pos.y()) > 10 && eye.y() - Ballistics.EYE <= s.self.pos.y() - s.mace.height(s.self.pos.y())) return null;
        }
        double up = m.at.y() - s.self.pos.y();
        if (s.mace.headroom < Math.min(25, up + 2)) return null;
        double land = 1, height = up;
        int fall = 10;
        if (e != null) {
            LiftReach.Drop p = LiftReach.drop(s, e, m.at, vel, m.tick);
            height = m.at.y() - p.targetY();
            if (height <= Ballistics.SMASH_MIN_FALL) return null;
            fall = p.fall();
            land = p.sure();
            if (e != s.target() && e.pearlFlight != null) {
                long left = e.pearlFlight.arrival() - s.tick;
                double miss = Vec3.horizontalDistance(m.at, e.pos);
                double off = Math.max(0, left - m.tick - fall) + Math.max(0, m.tick - left);
                land *= Ballistics.REACH / (Ballistics.REACH + miss) * (m.tick + fall) / (m.tick + fall + off);
            }
        }
        double smash = Ballistics.MACE_ATTACK + Ballistics.maceBonus(height, s.mace.density);
        // 扔完珍珠头还要转过去多少：每多等一 tick 剩下的误差约为上一 tick 的 0.28
        double turn = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot(Ballistics.direction(yaw, pitch), Ballistics.direction(m.yaw, m.pitch))))));
        double hit = hit(m, gap, 0.2 + turn * Math.pow(0.28, gap)) * angleFactor(pitch, control);
        int ticks = m.tick + fall;
        double score = hit * land * smash * NeedValue.H / ticks;
        return score <= 0 ? null : new Plan(yaw, pitch, gap, score, hit * land, height, ticks, m);
    }

    private static double dot(Vec3 a, Vec3 b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    /** 人下一 tick 的速度 */
    static Vec3 after(Snapshot s, Vec3 v, double yaw, double pitch) {
        if (s.self.onGround) return v;
        if (s.self.gliding) {
            double[] g = {v.x(), v.y(), v.z()};
            Ballistics.glideStep(g, yaw, pitch);
            return new Vec3(g[0], g[1], g[2]);
        }
        return new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
    }
}
