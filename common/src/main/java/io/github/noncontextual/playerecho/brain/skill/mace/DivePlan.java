package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Foresight;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 鞘翅俯冲的模型预测（docs/MACE.md §4.3 D2）：从当前状态起按原版滑翔 / 烟花 / 自由落体逐 tick 推演，
 * 每个候选俯仰（−30..80°，5° 一档，按 AimModel 的 Fitts 主运动转过去，航向跟目标）滑 n tick 后换胸甲，再自由落体，看换甲后第 g tick 起
 * 眼睛进不进目标碰撞箱的触及、进的时候摔落过没过重锤加成（滑翔里 vy &gt; −0.5 原版把摔落压到 1）。
 * 打分偏好：在触及里的 tick 多（横移的人留余量）、最近距离小、换甲 → 接触接近作者中位 4 tick、换甲那刻作者的 3.4 格水平 / 3.9 格高、
 * 换甲时的视线转到接触方向来得及。只做计算，不发按键。
 */
final class DivePlan {
    /** 规划用的触及（原版 3.0，留 0.2 给目标走位与准星） */
    static final double REACH = 2.8;
    /** 规划里航向每 tick 最多转多少度（滑翔中转弯靠 AimModel 跟踪） */
    static final double YAW_RATE = 12;
    static final int HORIZON = 30, FALL_TICKS = 12;
    /** 目标速度最多外推这么多 tick：走位的人会变向（同 AirStrike.hopeless） */
    static final int LEAD_CAP = 10;
    /** 换甲后的空中 WASD 包络按多少算（AirStrike 档 ≥ 2 照落点按 WASD） */
    static final double STEER_USE = 0.7;
    private static final double[] STEER = new double[FALL_TICKS + 1];
    static {
        for (int k = 1; k <= FALL_TICKS; k++) STEER[k] = STEER_USE * Ballistics.airSteer(k - 1, false);
    }
    /** 作者换甲点：离目标水平 3.4 格、比目标高 3.9 格；换甲 → 砸中位 4 tick（owner_elytra_mace §2 / §6） */
    static final double OWNER_H = 3.4, OWNER_ABOVE = 3.9, OWNER_K = 4;

    /**
     * ok：有能砸到的方案；swapNow：现在换甲就是（或接近）最好的；pitch / yaw：不换时这一 tick 要的视角；
     * swapIn：最好方案在几 tick 后换甲；miss：都砸不到时推演里离触及最近还差多少；beyond：都砸不到且目标已在身后（越过了）
     */
    record Result(boolean ok, boolean swapNow, double pitch, double yaw, int swapIn, double score, double nowScore, double miss, boolean beyond, Touch touch) {}

    // DIVE1228
    record Touch(int swap, int falling, double descent, double dx, double dz, double vertical) {
        int tick() { return swap + falling; }

        double chance(Snapshot.EnemyView target) {
            double spread = Foresight.drift(target, swap) * (falling + target.displayDelay());
            return Foresight.melee(dx, dz, vertical, STEER[falling], spread);
        }
    }

    /** 现在换甲的分数到这个就换，不再等"更好的"后面那一刻（目标会走、模型有误差，等下去换甲点会一直往后退） */
    static final double GOOD = 2.5;

    private DivePlan() {}

    private static double flat(double x, double z) {
        return Math.sqrt(x * x + z * z);
    }

    /** Reuses only exact repeated expressions from this one synchronous prediction. */
    private static final class Context {
        final Snapshot.EnemyView target;
        final Vec3[] positions;
        final MaceKit.TargetPath path;
        final double top, floor, ceiling;
        int projected, first;
        double descent, dx, dz, vertical;

        Touch touch(int swap) {
            return new Touch(swap, first, descent, dx, dz, vertical);
        }

        final int wanted, lag;
        final double[] velocity = new double[3], contact = new double[2];
        Context(Snapshot s, int wanted) {
            target = s.target();
            this.wanted = wanted;
            lag = Math.max(0, target.viewDelay) - target.displayDelay();
            int limit = target.onGround || s.predictTier < 3 ? LEAD_CAP : target.gliding ? 15 : HORIZON;
            positions = new Vec3[limit + 1];
            positions[0] = target.pos;
            path = MaceKit.TargetPath.of(s, target);
            top = target.height();
            floor = ground(s);
            ceiling = ElytraTiming.glideCeiling(s);
        }
        Vec3 at(int n) {
            int ahead = Math.min(positions.length - 1, Math.max(0, target.viewDelay) + n);
            while (projected < ahead) {
                path.advance(++projected);
                positions[projected] = new Vec3(path.x(), path.y(), path.z());
            }
            return positions[Math.max(0, ahead)];
        }
        double[] contact(double score, double miss) { contact[0] = score; contact[1] = miss; return contact; }
    }

    // THRUST1228
    static Result plan(Snapshot s, int g, int minSwap, int boost, double prevPitch) {
        return plan(s, g, minSwap, boost, prevPitch, 1);
    }

    /** want：想要的触及窗口 tick 数（斧破盾接锤要斧、切锤、锤三拍，传 4），够长的方案加分 */
    static Result plan(Snapshot s, int g, int minSwap, int boost, double prevPitch, int want) {
        return plan(s, g, minSwap, boost, prevPitch, want, 0);
    }

    static boolean reachesAfterBoost(Snapshot s, int g, int tail, int life, double prevPitch) {
        return plan(s, g, Ballistics.THRUST_DELAY, tail, prevPitch, 1, life).ok();
    }

    private static Result plan(Snapshot s, int g, int minSwap, int boost, double prevPitch, int want, int life) {
        Vec3 p = s.self.pos, v = s.self.vel;
        double[] st = {p.x(), p.y(), p.z(), v.x(), v.y(), v.z(), s.self.fallDistance, s.self.yaw};
        return plan(new Context(s, want), st, s.self.pitch, boost, 0, g, minSwap, prevPitch, life, null);
    }

    /** 先按 (pitch0, 航向跟目标) 滑 ahead tick 再规划：爬升段判断"再晚 ahead tick 推杆还来不来得及" */
    static Result planAfter(Snapshot s, int ahead, double pitch0, int boost, int g) {
        Vec3 p = s.self.pos, v = s.self.vel;
        double[] st = {p.x(), p.y(), p.z(), v.x(), v.y(), v.z(), s.self.fallDistance, s.self.yaw};
        Context data = new Context(s, 1);
        double pitch = s.self.pitch, from = pitch;
        int turnN = turnTicks(Math.abs(pitch0 - from));
        for (int n = 1; n <= ahead; n++) {
            pitch = from + (pitch0 - from) * minJerk((double) n / turnN);
            glide(data, st, n, pitch, n, boost, false);
        }
        return plan(data, st, pitch, Math.max(0, boost - ahead), ahead, g, 0, pitch, 0, null);
    }

    // RETURN1228
    private static final int LOW = -30, HIGH = 80, STEP = 5;

    static final class ReturnScan {
        private static final int COARSE = 3 * STEP, COUNT = HIGH / COARSE + 1;
        private static final double DROP = Ballistics.fallen(0, FALL_TICKS);
        private static final double KEEP = Ballistics.fallen(-1, FALL_TICKS) - DROP;
        private static final double CARRY = Ballistics.airDrift(FALL_TICKS);
        private int next, last, stride;
        int angles, glides, checks;

        Touch find(Snapshot s, double[] state, int ahead, double pitch, int boost, int g) {
            angles = glides = checks = 0;
            var data = new Context(s, 1);
            int first = Math.min(data.positions.length - 1, ahead + data.target.displayDelay());
            data.projected = Math.max(0, first - 1);
            return plan(data, state, pitch, boost, ahead, g, 0, pitch, 0, this).touch();
        }

        private int angle(boolean hit, double center, double miss) {
            if (angles < COUNT) return angles++ * COARSE;
            if (angles == COUNT) {
                if (!hit && !Double.isFinite(miss)) return HIGH + STEP;
                boolean all = !hit && miss == 0;
                next = all ? LOW : (int) center - STEP;
                last = all ? HIGH : (int) center + STEP;
                stride = all ? STEP : 2 * STEP;
            }
            while (next >= 0 && next % COARSE == 0) next += stride;
            if (next > last) return HIGH + STEP;
            int pitch = next;
            next += stride;
            angles++;
            return pitch;
        }

        private static double gap(double delta, double v) {
            double a = delta + v, b = delta + v * CARRY;
            return Math.max(0, Math.max(Math.min(a, b), Math.min(-a, -b)) - DiveForecast.HALF);
        }

        private boolean skip(Context data, double[] st, int tick, Vec3 target, double miss) {
            if (Double.isFinite(miss) && tick + data.target.displayDelay() >= data.positions.length - 1) {
                double reach = REACH + miss;
                double vy = st[4] > 0 && Double.isFinite(data.ceiling) ? 0 : st[4];
                double low = st[1] + Math.min(vy, vy * KEEP - DROP);
                if (low + Ballistics.EYE > target.y() + data.top + reach) return true;
                double dx = gap(st[0] - target.x(), st[3]), dz = gap(st[2] - target.z(), st[5]);
                double horizontal = reach + STEER[FALL_TICKS];
                if (dx * dx + dz * dz > horizontal * horizontal) return true;
            }
            checks++;
            return false;
        }
    }

    private static boolean swapNow(double nowScore, double bestScore) {
        return nowScore > Double.NEGATIVE_INFINITY && (nowScore >= bestScore - 0.25 || nowScore >= GOOD);
    }

    /** st = {x, y, z, vx, vy, vz, 摔落, yaw} */
    private static Result plan(Context data, double[] st0, double pitch0, int boost0, int t0, int g, int minSwap, double prevPitch, int life, ReturnScan back) {
        Vec3 tp0 = data.at(t0);
        double px = st0[0], pz = st0[2], vx = st0[3], vz = st0[5];
        double yawTo = Ballistics.yawTo(tp0.x() - px, tp0.z() - pz);
        double nowScore = Double.NEGATIVE_INFINITY, bestScore = Double.NEGATIVE_INFINITY, bestPitch = pitch0, bestMiss = Double.POSITIVE_INFINITY;
        double missPitch = pitch0;
        int bestN = -1;
        Touch immediate = null, best = null;
        if (minSwap <= 0) {
            double[] e = contact(data, st0, t0, g, pitch0);
            nowScore = e[0];
            if (Double.isFinite(nowScore)) immediate = data.touch(t0);
            if (back == null) bestMiss = e[1];
            else back.checks++;
        }
        double[] st = new double[8];
        double h0 = Math.hypot(tp0.x() - px, tp0.z() - pz);
        candidates: for (int grid = LOW; grid <= HIGH; grid += STEP) {
            int cand = grid;
            if (back != null) {
                if (nowScore >= GOOD || back.angles == ReturnScan.COUNT && swapNow(nowScore, bestScore)) break;
                cand = back.angle(best != null, best == null ? missPitch : bestPitch, bestMiss);
                if (cand > HIGH) break;
            }
            System.arraycopy(st0, 0, st, 0, 8);
            double pitch = pitch0, candMiss = Double.POSITIVE_INFINITY, closest = Double.POSITIVE_INFINITY;
            int turnN = turnTicks(Math.abs(cand - pitch0));
            for (int n = 1; n <= HORIZON; n++) {
                pitch = pitch0 + (cand - pitch0) * minJerk((double) n / turnN);
                boolean fresh = life > 0 && n >= Ballistics.THRUST_DELAY && n <= Ballistics.THRUST_DELAY + life;
                glide(data, st, t0 + n, pitch, n, boost0, fresh);
                if (back != null) back.glides++;
                if (st[1] <= data.floor) break;
                Vec3 tp = data.at(t0 + n);
                // 只认一次进场：已经朝目标靠近过、又在水平上越过它（离它又远了 1 格）就停，不算从头顶飞过去再绕回来的方案
                double h = flat(tp.x() - st[0], tp.z() - st[2]);
                if (h < closest) closest = h;
                if (h > closest + 1 && closest < h0 - 0.5) break;
                if (n < minSwap) continue;
                if (back != null && back.skip(data, st, t0 + n, tp, Math.min(candMiss, bestMiss))) continue;
                double[] e = contact(data, st, t0 + n, g, pitch);
                double sc = e[0] - 0.1 * n - 0.01 * Math.abs(cand - prevPitch);
                if (sc > bestScore || back != null && best != null && sc == bestScore && cand < bestPitch) {
                    bestScore = sc;
                    bestPitch = cand;
                    bestN = n;
                    best = data.touch(t0 + n);
                    if (life > 0) break candidates;
                }
                candMiss = Math.min(candMiss, e[1]);
            }
            if (candMiss < bestMiss) {
                bestMiss = candMiss;
                missPitch = cand;
            }
        }
        boolean ok = bestScore > Double.NEGATIVE_INFINITY || nowScore > Double.NEGATIVE_INFINITY;
        if (!ok) {
            // 都砸不到：目标在身后（正在远离）就是越过了
            boolean beyond = vx * (tp0.x() - px) + vz * (tp0.z() - pz) < 0 && Math.hypot(vx, vz) > 0.2;
            return new Result(false, false, missPitch, yawTo, -1, Double.NEGATIVE_INFINITY, nowScore, bestMiss, beyond, null);
        }
        boolean now = swapNow(nowScore, bestScore);
        // 航向对准预计接触时目标的位置（横移的人瞄他会去的地方）
        Vec3 aim = data.at(t0 + (now ? 0 : bestN) + (int) OWNER_K);
        return new Result(true, now, bestPitch, Ballistics.yawTo(aim.x() - px, aim.z() - pz), now ? 0 : bestN, Math.max(nowScore, bestScore), nowScore, 0, false, now ? immediate : best);
    }

    /** 俯仰甩过 amp 度要几 tick：AimModel 的 Fitts 主运动（aim 档 3：1.0 + 1.7·log₂(1 + A/10)，转头速度按 1） */
    static int turnTicks(double amp) {
        return Math.max(1, (int) Math.round(1.0 + 1.7 * Math.log(1 + amp / 10) / Math.log(2)));
    }

    /** 最小加加速度位置曲线 10τ³ − 15τ⁴ + 6τ⁵（τ 截断到 [0, 1]） */
    static double minJerk(double t) {
        if (t >= 1) return 1;
        return t <= 0 ? 0 : t * t * t * (10 - 15 * t + 6 * t * t);
    }

    // THRUST1228
    private static void glide(Context data, double[] st, int n, double pitch, int moved, int left, boolean fresh) {
        Vec3 tp = data.at(n);
        double want = Ballistics.yawTo(tp.x() - st[0], tp.z() - st[2]);
        st[7] += Math.max(-YAW_RATE, Math.min(YAW_RATE, Angles.signedDiff(want, st[7])));
        double yaw = st[7];
        double[] v = data.velocity;
        v[0] = st[3]; v[1] = st[4]; v[2] = st[5];
        Vec3 look = Ballistics.direction(yaw, pitch);
        double motion = ElytraTiming.glide(st, v, look, data.ceiling, moved, left, fresh);
        st[3] = v[0];
        st[4] = v[1];
        st[5] = v[2];
        if (motion < 0) st[6] -= motion;
        if (motion > Ballistics.GLIDE_SAFE_VY && st[6] > 1) st[6] = 1;
    }

    static Touch immediate(Snapshot s, double[] st, int delay, double pitch) {
        Context data = new Context(s, 1);
        return Double.isFinite(contact(data, st, 0, delay, pitch)[0]) ? data.touch(0) : null;
    }

    /**
     * 现在换胸甲之后的自由落体（水平 × 0.91、竖直 (v − 0.08) × 0.98）：{分数, 离触及最近还差多少}；砸不到分数为 −∞。
     * 能砸 = 第 g tick 起有 tick 眼睛到目标碰撞箱 ≤ REACH、在下落、摔落 &gt; 1.6，且换甲时的视线来得及转到接触方向
     */
    static double[] contact(Snapshot s, double[] st, int t0, int g, double pitch) {
        return contact(new Context(s, 1), st, t0, g, pitch);
    }

    private static double[] contact(Context data, double[] st, int t0, int g, double pitch) {
        double px = st[0], py = st[1], pz = st[2], vx = st[3], vy = st[4], vz = st[5], fd = st[6], yaw = st[7];
        double top = data.top, floor = data.floor, limit = ElytraTiming.chestCeiling(data.ceiling, py);
        Vec3 at0 = data.at(t0);
        int window = 0, first = -1;
        double dmin = Double.POSITIVE_INFINITY;
        for (int k = 1; k <= FALL_TICKS; k++) {
            px += vx;
            py += vy;
            pz += vz;
            fd = vy > 0 ? 0 : fd - vy;
            if (py > limit) {
                py = limit;
                vy = 0;
            }
            if (py <= floor) break;
            Vec3 at = data.at(t0 + k - data.lag);
            double ex = px, ey = py + Ballistics.EYE, ez = pz;
            double dx = Math.max(0, Math.abs(ex - at.x()) - 0.3), dz = Math.max(0, Math.abs(ez - at.z()) - 0.3);
            double dy = ey < at.y() ? at.y() - ey : Math.max(0, ey - (at.y() + top));
            // 换甲后空中 WASD 能补的水平位移（Ballistics.airSteer，按七成算：八方向量化、转头后才按得准）
            double hz = Math.max(0, flat(dx, dz) - STEER[k]);
            double d = Math.sqrt(hz * hz + dy * dy);
            if (data.lag > 0 && d <= REACH) {
                Vec3 physical = data.at(t0 + k);
                if (physical != at) d = Math.max(d, Math.sqrt(DiveForecast.distanceSquared(ex, ey, ez,
                        physical.x(), physical.y(), physical.z(), top, STEER[k])) - Range.ATTACK_TOLERANCE);
            }
            dmin = Math.min(dmin, d);
            if (k >= g && d <= REACH && vy < 0 && fd > Ballistics.SMASH_MIN_FALL + 0.1) {
                if (first < 0) {
                    Vec3 aim = data.target.boxPoint(new Vec3(ex, ey, ez), at);
                    double ax = aim.x() - ex, az = aim.z() - ez;
                    double needPitch = Ballistics.pitchTo(ax, aim.y() - ey, az), needYaw = Ballistics.yawTo(ax, az);
                    double turn = Math.hypot(Angles.signedDiff(yaw, needYaw) * Math.cos(Math.toRadians(needPitch)), needPitch - pitch);
                    if (turn <= 15 + 10 * (k - 1)) {
                        first = data.first = k;
                        data.descent = fd;
                        data.dx = ex - at.x();
                        data.dz = ez - at.z();
                        data.vertical = dy;
                    }
                }
                if (first >= 0) window++;
            }
            vx *= 0.91;
            vz *= 0.91;
            vy = Ballistics.nextFallVy(vy);
        }
        double miss = Math.max(0, dmin - REACH);
        if (window == 0) return data.contact(Double.NEGATIVE_INFINITY, miss);
        double score = Math.min(window, 4) + 0.6 * (REACH - dmin) - 0.1 * Math.abs(first - OWNER_K)
                + (data.wanted > 1 && window >= data.wanted ? 2 : 0);
        double h0 = flat(st[0] - at0.x(), st[2] - at0.z()), above0 = st[1] - at0.y();
        // 作者换甲点只当轻偏好（同样能砸时贴近它）
        score -= 0.05 * Math.min(6, Math.abs(h0 - OWNER_H) + Math.abs(above0 - OWNER_ABOVE));
        return data.contact(score, miss);
    }

    /** 脚下地面高度（MaceView 探到的；没探到按目标脚下） */
    static double ground(Snapshot s) {
        if (!s.target().onGround) return DiveForecast.support(s);
        double h = s.mace.height(s.self.pos.y()), t = s.target().pos.y() - 0.01;
        return Double.isNaN(h) ? t : Math.min(t, s.self.pos.y() - h);
    }
}
