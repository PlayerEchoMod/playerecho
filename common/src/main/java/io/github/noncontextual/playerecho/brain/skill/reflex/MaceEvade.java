package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.function.IntUnaryOperator;

/**
 * 头顶有人砸下来时自己能怎么动（COUNTER1218，docs/design/tier0_reach_1218.md §八）：疾跑、跳起来长矛突进、扔珍珠、拉升、不改走法。
 * 每种都推出自己每 tick 在哪，再让对手一路朝我拐着落，离他的触及还差多少换成挨砸的概率；选哪种由 MaceDefence 按血量比
 */
final class MaceEvade {
    enum Way { STAY, RUN, LUNGE, PEARL, WIND, ROCKET }

    /** 去哪边、珍珠落多远、再等几 tick 动手最好、那样还会挨砸的概率 */
    record Plan(Way way, double dx, double dz, double far, int slack, double risk) {}

    /** 珍珠能落的距离（格）：近的往下扔、落得快，远的飞得久、躲得开 */
    private static final double[] PEARL_FAR = {4, 7, 10, 14, 19, 25};
    private static final double[] NO_FAR = {0};
    /** 脚下比珍珠出手点低多少（负 = 往下） */
    static final double FEET = Ballistics.PEARL_EYE_DROP - DiveForecast.EYE;
    private static final int N = DiveForecast.HORIZON;
    private static final double JUMP_VY = 0.42, JUMP_PUSH = 0.2, LUNGE = 0.458;
    /** 推演的误差（格）：看到的位置晚几 tick、他也许还有矛 */
    private static final double SPREAD = 0.5;
    /** 滑翔时每 tick 能把速度的一成转到视线方向（原版 calcGlidingVelocity） */
    private static final double GLIDE_TURN = 0.1;
    /** 重新对准要几 tick；准星还没压过来时他会朝我来的概率（推断，没有单独测过） */
    private static final int REAIM = 5;
    private static final double MAY_COME = 0.5;
    /** 风弹从起手到离地、离地速度；烟花起飞到离地、之后每 tick 升多少 */
    private static final int WIND_PREP = 8, ROCKET_PREP = 14;
    private static final double WIND_VY = 1.17, ROCKET_RISE = 1.0;

    private MaceEvade() {}

    static boolean stocked(Way w, Snapshot s) {
        MaceView m = s.mace;
        return switch (w) {
            case STAY -> true;
            case RUN, WIND, ROCKET -> s.self.onGround;
            case LUNGE -> m.spear >= 0 && m.lunge > 0 && m.fed && m.attackCharge >= 1 && !s.self.usingItem && !s.self.inWater && !s.self.gliding && !s.self.vehicle;
            case PEARL -> m.pearl >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.PEARL) && !s.self.usingItem && !s.self.vehicle && s.self.onGround;
        };
    }

    /** 离他的触及还差 gap 格时挨砸的概率 */
    static double risk(double gap) {
        return 1 / (1 + Math.exp(gap / SPREAD * 2));
    }

    static Plan best(Way w, Snapshot s, MaceDefence.Eval e, double dx, double dz, IntUnaryOperator turnTicks) {
        if (!e.f().threat() || !stocked(w, s)) return null;
        if (w == Way.STAY || w == Way.WIND || w == Way.ROCKET) return new Plan(w, dx, dz, 0, 0, risk(w, s, e, dx, dz, 0, 0, 0));
        double ax = s.self.pos.x() - e.f().first().x(), az = s.self.pos.z() - e.f().first().z(), al = Math.hypot(ax, az);
        double[][] dirs = {{dx, dz}, {-dx, -dz}, al < 0.3 ? new double[]{-dz, dx} : new double[]{ax / al, az / al}};
        if (w == Way.PEARL) {
            double[] a = dirs[2];
            dirs = new double[][]{dirs[0], dirs[1], a, {-a[1], a[0]}, {a[1], -a[0]}, {-a[0], -a[1]}};
        }
        // 珍珠的落点多，等待的 tick 隔着试，免得算太久
        int step = w == Way.PEARL ? Math.max(1, e.eta() / 5) : 1;
        Plan best = null;
        for (double[] d : dirs) for (double far : w == Way.PEARL ? PEARL_FAR : NO_FAR) {
            if (!safe(w, s, d[0], d[1], far)) continue;
            double turned = Math.abs(Angles.wrap(Ballistics.yawTo(d[0], d[1]) - s.self.yaw));
            int fly = 0;
            if (w == Way.PEARL) {
                double pitch = pearlPitch(s, d[0], d[1], far), ticks = Ballistics.pearlTicks(pitch, FEET, s.self.vel.x() * d[0] + s.self.vel.z() * d[1], 0);
                if (!(ticks < e.eta())) continue;
                fly = (int) Math.ceil(ticks);
                turned = Math.max(turned, Math.abs(pitch - s.self.pitch));
            }
            int turn = turnTicks.applyAsInt((int) Math.ceil(turned));
            for (int x = 0; x <= e.eta(); x += step) {
                double r = risk(w, s, e, d[0], d[1], far, fly, turn + x);
                if (best == null || r < best.risk - 0.01) best = new Plan(w, d[0], d[1], far, x, r);
            }
        }
        return best;
    }

    /** 他也许比推演早到几 tick（再展翅、补烟花）：各种早法取平均（推断，没有单独测过） */
    private static final int[] EARLY = {0, 3, 6};

    private static double risk(Way w, Snapshot s, MaceDefence.Eval e, double dx, double dz, double far, int fly, int go) {
        double sum = 0;
        for (int early : EARLY) sum += risk(w, s, e, dx, dz, far, fly, go, Math.min(early, e.eta()));
        return sum / EARLY.length;
    }

    /** 他早到 early tick，等于我晚动手这么久 */
    private static double risk(Way w, Snapshot s, MaceDefence.Eval e, double dx, double dz, double far, int fly, int go, int early) {
        int lag = Math.max(0, e.f().etaMin() - e.eta());
        var v = e.v();
        DiveForecast.Body b = e.b0() != null ? e.b0()
                : DiveForecast.observed(v.pos.x(), v.pos.y(), v.pos.z(), v.vel.x(), v.vel.y(), v.vel.z(), v.gliding);
        double[][] me = path(w, s, dx, dz, far, fly, lag + go + early);
        double r;
        if (v.gliding && !e.setup()) {
            double turn = GLIDE_TURN * Math.sqrt(b.vx() * b.vx() + b.vy() * b.vy() + b.vz() * b.vz());
            r = risk(DiveForecast.glideClearance(b, me, s.self.pos.y(), turn));
        } else r = risk(DiveForecast.clearance(b, e.b0() != null ? e.fall0() : 1, e.start(), me, s.self.pos.y(), Ballistics.AIR_ACCEL_SPRINT));
        // 他看见我挪了以后还有时间重新对准（展翅、突进、珍珠都行）：动得早会被跟上，此刻没对着我也不等于不砸我
        int shown = go + fly;
        return e.eta() - early - shown > REAIM ? Math.max(r, MAY_COME) : r;
    }

    private static boolean safe(Way w, Snapshot s, double dx, double dz, double pearl) {
        double far = switch (w) {
            case STAY, WIND, ROCKET -> 0;
            case RUN -> 3;
            case LUNGE -> Math.max(3, LUNGE * s.mace.lunge * Ballistics.airDrift(8));
            case PEARL -> pearl;
        };
        for (double d = w == Way.PEARL ? far - 1 : 1; d <= far + 1; d++)
            if (!s.idle.safe(new Vec3(s.self.pos.x() + dx * d, s.self.pos.y(), s.self.pos.z() + dz * d))) return false;
        return true;
    }

    static double pearlPitch(Snapshot s, double dx, double dz, double far) {
        return Ballistics.pearlPitch(far, FEET, s.self.vel.x() * dx + s.self.vel.z() * dz, 0);
    }


    /** 第 go tick 动手时，我每 tick 的脚下位置 */
    static double[][] path(Way w, Snapshot s, double dx, double dz, double far, int fly, int go) {
        double[][] at = new double[N + 1][];
        double x = s.self.pos.x(), y = s.self.pos.y(), z = s.self.pos.z(), vx = s.self.vel.x(), vz = s.self.vel.z(), vy = 0, floor = y;
        boolean ground = s.self.onGround;
        int land = w == Way.PEARL ? go + 1 + fly : 0, jump = ground ? 1 : 0;
        at[0] = new double[]{x, y, z};
        for (int k = 1; k <= N; k++) {
            if (w == Way.PEARL && k == land) {
                x = s.self.pos.x() + dx * far;
                z = s.self.pos.z() + dz * far;
                vx = vz = 0;
            }
            if (w == Way.LUNGE && ground && k == go + 1) {
                vy = JUMP_VY;
                vx += dx * JUMP_PUSH;
                vz += dz * JUMP_PUSH;
                ground = false;
            }
            if (w == Way.LUNGE && k == go + 1 + jump) {
                vx += dx * LUNGE * s.mace.lunge;
                vz += dz * LUNGE * s.mace.lunge;
            }
            if (w == Way.WIND && k == go + 1 + WIND_PREP) {
                vy = WIND_VY;
                ground = false;
            }
            if (w == Way.ROCKET && k > go + ROCKET_PREP) {
                y += ROCKET_RISE;
                ground = false;
            }
            if (k > go && (w == Way.RUN || w == Way.LUNGE)) {
                double a = ground ? DiveForecast.SPRINT_ACCEL : Ballistics.AIR_ACCEL_SPRINT;
                vx += a * dx;
                vz += a * dz;
            }
            x += vx;
            z += vz;
            // 滑翔几乎不减速；竖直照此刻的速度走
            if (w == Way.STAY && !ground) y += s.self.vel.y();
            double drag = w == Way.STAY && s.self.gliding ? 0.99 : ground ? DiveForecast.GROUND_DECAY : DiveForecast.DRAG_XZ;
            vx *= drag;
            vz *= drag;
            if ((w == Way.LUNGE || w == Way.WIND) && !ground) {
                y += vy;
                vy = (vy - DiveForecast.G) * DiveForecast.DRAG_Y;
                if (y <= floor) {
                    y = floor;
                    ground = true;
                }
            }
            at[k] = new double[]{x, y, z};
        }
        return at;
    }
}
