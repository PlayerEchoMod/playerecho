package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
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
    /** 作者换甲点：离目标水平 3.4 格、比目标高 3.9 格；换甲 → 砸中位 4 tick（owner_elytra_mace §2 / §6） */
    static final double OWNER_H = 3.4, OWNER_ABOVE = 3.9, OWNER_K = 4;

    /**
     * ok：有能砸到的方案；swapNow：现在换甲就是（或接近）最好的；pitch / yaw：不换时这一 tick 要的视角；
     * swapIn：最好方案在几 tick 后换甲；miss：都砸不到时推演里离触及最近还差多少；beyond：都砸不到且目标已在身后（越过了）
     */
    record Result(boolean ok, boolean swapNow, double pitch, double yaw, int swapIn, double score, double nowScore, double miss, boolean beyond) {}

    /** 现在换甲的分数到这个就换，不再等"更好的"后面那一刻（目标会走、模型有误差，等下去换甲点会一直往后退） */
    static final double GOOD = 2.5;

    private DivePlan() {}

    private static double flat(double x, double z) {
        return Math.sqrt(x * x + z * z);
    }

    /** Reuses only exact repeated expressions from this one synchronous prediction. */
    private static final class Context {
        final Snapshot snapshot;
        final Snapshot.EnemyView target;
        final Vec3[] positions = new Vec3[LEAD_CAP + 1];
        final double eyeHeight, top, floor;
        /** 换甲后第 k tick 前空中 WASD 能补的水平位移 */
        final double[] steer = new double[FALL_TICKS + 1];
        final int wanted;
        final double[] velocity = new double[3], contact = new double[2];
        Context(Snapshot s, int wanted) {
            snapshot = s; target = s.target();
            this.wanted = wanted;
            for (int k = 1; k <= FALL_TICKS; k++) steer[k] = STEER_USE * Ballistics.airSteer(k - 1, false);
            for (int n = 0; n <= LEAD_CAP; n++) positions[n] = MaceKit.ahead(s, target, n);
            eyeHeight = Math.max(0.5, target.eye.y() - target.pos.y());
            top = eyeHeight / 0.9; floor = ground(s);
        }
        Vec3 at(int n) {
            int ahead = Math.min(LEAD_CAP, Math.max(0, target.viewDelay) + n);
            return ahead < 0 ? MaceKit.ahead(snapshot, target, ahead) : positions[ahead];
        }
        double[] contact(double score, double miss) { contact[0] = score; contact[1] = miss; return contact; }
    }

    /** 从快照当前状态规划；boost = 还剩几 tick 烟花推进（打算现在放一发就传寿命），minSwap = 最早几 tick 后才换甲 */
    static Result plan(Snapshot s, int g, int minSwap, int boost, double prevPitch) {
        return plan(s, g, minSwap, boost, prevPitch, 1);
    }

    /** want：想要的触及窗口 tick 数（斧破盾接锤要斧、切锤、锤三拍，传 4），够长的方案加分 */
    static Result plan(Snapshot s, int g, int minSwap, int boost, double prevPitch, int want) {
        Vec3 p = s.self.pos, v = s.self.vel;
        double[] st = {p.x(), p.y(), p.z(), v.x(), v.y(), v.z(), s.self.fallDistance, s.self.yaw};
        return plan(s, new Context(s, want), st, s.self.pitch, boost, 0, g, minSwap, prevPitch);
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
            boost = glide(data, st, n, pitch, boost);
        }
        return plan(s, data, st, pitch, boost, ahead, g, 0, pitch);
    }

    /** st = {x, y, z, vx, vy, vz, 摔落, yaw} */
    private static Result plan(Snapshot s, Context data, double[] st0, double pitch0, int boost0, int t0, int g, int minSwap, double prevPitch) {
        Vec3 tp0 = data.at(t0);
        double px = st0[0], pz = st0[2], vx = st0[3], vz = st0[5];
        double yawTo = Ballistics.yawTo(tp0.x() - px, tp0.z() - pz);
        double nowScore = Double.NEGATIVE_INFINITY, bestScore = Double.NEGATIVE_INFINITY, bestPitch = pitch0, bestMiss = Double.POSITIVE_INFINITY;
        double missPitch = pitch0;
        int bestN = -1;
        if (minSwap <= 0) {
            double[] e = contact(data, st0, t0, g, pitch0);
            nowScore = e[0];
            bestMiss = e[1];
        }
        double[] st = new double[8];
        double h0 = Math.hypot(tp0.x() - px, tp0.z() - pz);
        for (int cand = -30; cand <= 80; cand += 5) {
            System.arraycopy(st0, 0, st, 0, 8);
            double pitch = pitch0, candMiss = Double.POSITIVE_INFINITY, closest = Double.POSITIVE_INFINITY;
            int boost = boost0, turnN = turnTicks(Math.abs(cand - pitch0));
            for (int n = 1; n <= HORIZON; n++) {
                pitch = pitch0 + (cand - pitch0) * minJerk((double) n / turnN);
                boost = glide(data, st, t0 + n, pitch, boost);
                if (st[1] <= data.floor) break;
                Vec3 tp = data.at(t0 + n);
                // 只认一次进场：已经朝目标靠近过、又在水平上越过它（离它又远了 1 格）就停，不算从头顶飞过去再绕回来的方案
                double h = flat(tp.x() - st[0], tp.z() - st[2]);
                if (h < closest) closest = h;
                if (h > closest + 1 && closest < h0 - 0.5) break;
                if (n < minSwap) continue;
                double[] e = contact(data, st, t0 + n, g, pitch);
                double sc = e[0] - 0.1 * n - 0.01 * Math.abs(cand - prevPitch);
                if (sc > bestScore) {
                    bestScore = sc;
                    bestPitch = cand;
                    bestN = n;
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
            return new Result(false, false, missPitch, yawTo, -1, Double.NEGATIVE_INFINITY, nowScore, bestMiss, beyond);
        }
        boolean now = nowScore > Double.NEGATIVE_INFINITY && (nowScore >= bestScore - 0.25 || nowScore >= GOOD);
        // 航向对准预计接触时目标的位置（横移的人瞄他会去的地方）
        Vec3 aim = data.at(t0 + (now ? 0 : bestN) + (int) OWNER_K);
        return new Result(true, now, bestPitch, Ballistics.yawTo(aim.x() - px, aim.z() - pz), now ? 0 : bestN, Math.max(nowScore, bestScore), nowScore, 0, false);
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

    /** 滑翔一 tick（航向按 YAW_RATE 转向目标；先烟花推进，再原版滑翔速度，再移动；vy &gt; −0.5 时摔落压到 1）；返回剩余推进 tick */
    private static int glide(Context data, double[] st, int n, double pitch, int boost) {
        Vec3 tp = data.at(n);
        double want = Ballistics.yawTo(tp.x() - st[0], tp.z() - st[2]);
        st[7] += Math.max(-YAW_RATE, Math.min(YAW_RATE, Angles.signedDiff(want, st[7])));
        double yaw = st[7];
        double[] v = data.velocity;
        v[0] = st[3]; v[1] = st[4]; v[2] = st[5];
        if (boost > 0) Ballistics.fireworkStep(v, Ballistics.direction(yaw, pitch));
        Ballistics.glideStep(v, yaw, pitch);
        st[0] += v[0];
        st[1] += v[1];
        st[2] += v[2];
        st[3] = v[0];
        st[4] = v[1];
        st[5] = v[2];
        if (v[1] < 0) st[6] -= v[1];
        if (v[1] > Ballistics.GLIDE_SAFE_VY && st[6] > 1) st[6] = 1;
        return Math.max(0, boost - 1);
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
        double eyeH = data.eyeHeight, top = data.top, floor = data.floor;
        Vec3 at0 = data.at(t0);
        int window = 0, first = -1;
        double dmin = Double.POSITIVE_INFINITY, turn = 0;
        for (int k = 1; k <= FALL_TICKS; k++) {
            px += vx;
            py += vy;
            pz += vz;
            if (vy < 0) fd -= vy;
            if (py <= floor) break;
            Vec3 at = data.at(t0 + k);
            double ex = px, ey = py + Ballistics.EYE, ez = pz;
            double dx = Math.max(0, Math.abs(ex - at.x()) - 0.3), dz = Math.max(0, Math.abs(ez - at.z()) - 0.3);
            double dy = ey < at.y() ? at.y() - ey : Math.max(0, ey - (at.y() + top));
            // 换甲后空中 WASD 能补的水平位移（Ballistics.airSteer，按七成算：八方向量化、转头后才按得准）
            double hz = Math.max(0, flat(dx, dz) - data.steer[k]);
            double d = Math.sqrt(hz * hz + dy * dy);
            dmin = Math.min(dmin, d);
            if (k >= g && d <= REACH && vy < 0 && fd > Ballistics.SMASH_MIN_FALL + 0.1) {
                window++;
                if (first < 0) {
                    first = k;
                    // 换甲时的视线 → 接触时目标上半身的方向：AimModel 一次甩动约 10°/tick，第 1 tick 不动
                    double ty = at.y() + eyeH * 0.8 - ey, th = Math.hypot(at.x() - ex, at.z() - ez);
                    double needPitch = Ballistics.pitchTo(ty, th), needYaw = Ballistics.yawTo(at.x() - ex, at.z() - ez);
                    turn = Math.hypot(Angles.signedDiff(yaw, needYaw) * Math.cos(Math.toRadians(needPitch)), needPitch - pitch);
                }
            }
            vx *= 0.91;
            vz *= 0.91;
            vy = Ballistics.nextFallVy(vy);
        }
        double miss = Math.max(0, dmin - REACH);
        if (window == 0 || turn > 15 + 10 * (first - 1)) return data.contact(Double.NEGATIVE_INFINITY, miss);
        double score = Math.min(window, 4) + 0.6 * (REACH - dmin) - 0.1 * Math.abs(first - OWNER_K)
                + (data.wanted > 1 && window >= data.wanted ? 2 : 0);
        double h0 = flat(st[0] - at0.x(), st[2] - at0.z()), above0 = st[1] - at0.y();
        // 作者换甲点只当轻偏好（同样能砸时贴近它）
        score -= 0.05 * Math.min(6, Math.abs(h0 - OWNER_H) + Math.abs(above0 - OWNER_ABOVE));
        return data.contact(score, miss);
    }

    /** 脚下地面高度（MaceView 探到的；没探到按目标脚下） */
    static double ground(Snapshot s) {
        double h = s.mace.height(s.self.pos.y()), t = s.target().pos.y() - 0.01;
        return Double.isNaN(h) ? t : Math.min(t, s.self.pos.y() - h);
    }
}
