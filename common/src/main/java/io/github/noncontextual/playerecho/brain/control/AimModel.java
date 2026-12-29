package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Rng;

/**
 * B1b 转头模型（docs/SKILLS.md §3.7.3），纯计算，每兵一份状态。输入当前朝向与目标朝向，输出本 tick 实际转到的朝向：
 * 目标偏开超过 throwDeg 时开始一次主运动（Fitts 时长 N、最小加加速度轨迹、终点误差按幅度抽）；主运动走完后误差按 τ 衰减、
 * 叠加 OU 漂移，按 trackGain 跟踪；剩余又超过 throwDeg 就开始一次修正甩动。每 tick 的转动按灵敏度步长量化，余数留到下一 tick。
 * 没有单 tick 硬上限：峰值由 N 决定（约 1.875·A/N）。
 */
public final class AimModel {
    /**
     * @param a / b      Fitts 时长 N = speed·(a + b·log₂(1 + A/w)) tick
     * @param over       沿运动方向终点误差的均值（× 幅度，正 = 过冲）
     * @param sdAlong    沿运动方向终点误差的标准差（× 幅度）
     * @param sdCross    横向终点误差的标准差（× 幅度）
     * @param floor      与幅度无关的终点误差标准差（度）
     * @param tau        主运动后误差衰减的时间常数（tick）
     * @param ouDeg      OU 漂移的稳态标准差（度）
     * @param quantum    灵敏度量化步长（度），≤ 0 不量化
     * @param pursuitGain 平滑追踪（F6a）：跟着在动的目标时每 tick 的增益下限，0 = 不做（改前写法）
     */
    public record Params(double a, double b, double w, double over, double sdAlong, double sdCross, double floor, double tau,
                         double ouDeg, double ouTheta, double trackGain, double throwDeg, double speed, double quantum, int fbDelay, double pursuitGain) {
        /** 视觉修正延迟取默认 FB_DELAY，不做平滑追踪 */
        public Params(double a, double b, double w, double over, double sdAlong, double sdCross, double floor, double tau,
                      double ouDeg, double ouTheta, double trackGain, double throwDeg, double speed, double quantum) {
            this(a, b, w, over, sdAlong, sdCross, floor, tau, ouDeg, ouTheta, trackGain, throwDeg, speed, quantum, FB_DELAY, 0);
        }

        /** 完全体：没有误差，一 tick 转到位，之后每 tick 跟满 */
        public Params perfect() {
            return new Params(a, b, w, 0, 0, 0, 0, tau, 0, ouTheta, 1, throwDeg, 0, quantum, fbDelay, 1);
        }
    }

    /**
     * 平滑追踪（F6a，docs/design/shield_axe_093.md F6）的门槛：跟着目标瞄（不是 steady）时，本 tick 申请的方向比上一 tick 挪了
     * (PURSUIT_MIN, PURSUIT_MAX] 度算"目标在动、我在跟"；挪得更多是换目标 / 目标绕到身后，照旧重新计划
     */
    static final double PURSUIT_MIN = 0.3, PURSUIT_MAX = 20;
    /**
     * 平滑追踪的增益下限只在已经大致跟上（偏差 ≤ PURSUIT_ERR 度）时生效：大角度的捕获甩动照旧按最小加加速度起步，1 tick 到位率（AC-PA-3）不变；
     * 不设这条时 45°–180° 甩向漂移目标的 1 tick 到位从 4.4% 升到 15.1%。不中止重来不受这条限制
     */
    static final double PURSUIT_ERR = 40;

    /**
     * 视觉修正的默认延迟（tick）：准星离开目标后要看见（服务端到客户端 1 + 插值 1）才开始修正，约 100 ms，
     * 与 reaction 档 r_simple 的下限同量级（docs/SKILLS.md §3.7.3 视觉修正，b1fix 2026-10-26）
     */
    public static final int FB_DELAY = 2;

    /**
     * 瞄着有大小的目标时 OU 稳态标准差 = min(ouDeg, FITTS_K × 角半径)。Fitts 有效宽度 We = 4.133σ 对应 96% 落在目标内，即 σ ≈ 半宽 / 2；
     * 实战不是 96%，取 0.7（半宽内约 85%）。档位的 ouDeg 仍是上限：远处的小目标、跟不上的快目标照样漂（b1fix）
     */
    public static final double FITTS_K = 0.7;

    private final Params p;
    private final Rng rng;
    /** 盯着带碰撞箱的目标时用它转；null = 照旧按主运动跟 */
    private final HandTrack hand;
    private double lastYaw, lastPitch;
    /** 主运动：第 k 步 / 共 n 步，开始时的幅度；k ≥ n = 没有主运动 */
    private int k, n;
    private double amp;
    private double errYaw, errPitch, ouYaw, ouPitch, restYaw, restPitch;
    /** errYaw 里终点底噪那一份（头顶附近按偏航度数加、不随 1 / c 放大） */
    private double floorYaw;
    /** 统计：上一次 step 是否开始了一次甩动 */
    private boolean threw;
    /** 准星连续落在目标容差外的 tick 数（视觉修正，只在给了容差时计） */
    private int off;
    /** 上一 tick 申请的朝向（平滑追踪判"目标在动"）；NaN = 上一 tick 没有跟目标 */
    private double lastDesYaw = Double.NaN, lastDesPitch = Double.NaN;

    public AimModel(Params p, Rng rng) {
        this(p, null, rng);
    }

    AimModel(Params p, HandTrack.Params hand, Rng rng) {
        this.p = p;
        this.rng = rng;
        this.hand = hand == null ? null : new HandTrack(hand, p.speed(), rng);
    }

    /** 参数一样：换一份只会丢掉转到一半的状态 */
    public boolean same(AimModel o) {
        return p.equals(o.p) && (hand == null ? o.hand == null : o.hand != null && hand.params().equals(o.hand.params()));
    }

    /** 从 aim 的档表建；完全体没有手的误差 */
    public static AimModel of(Params p, io.github.noncontextual.playerecho.brain.data.ProfParams t, boolean perfect, Rng rng) {
        if (perfect) return new AimModel(p.perfect(), rng);
        return new AimModel(p, new HandTrack.Params(t.need("handLag"), t.need("handLead"), t.need("handBias"), t.need("handTheta"),
                t.need("handDead"), t.need("handDeadPitch"), t.need("handGain"), t.need("handFollow"), t.need("handEase"), t.need("handNoise")), rng);
    }

    /** 灵敏度 s（0–1，原版选项的小数形式）对应的最小转动步长（度）：(s·0.6 + 0.2)³ · 8 · 0.15 */
    public static double quantum(double s) {
        double f = s * 0.6 + 0.2;
        return f * f * f * 8 * 0.15;
    }

    /** 从朝向 (curYaw, curPitch) 转向 (desYaw, desPitch)，返回本 tick 结束时的 {yaw, pitch}；yaw 不取模（与原版一样连续） */
    public float[] step(float curYaw, float curPitch, float desYaw, float desPitch) {
        return step(curYaw, curPitch, desYaw, desPitch, 0, false);
    }

    /**
     * 同上，另带：
     * tolDeg —— 目标在屏幕上的角半径（度）。&gt; 0 时做视觉修正：主运动走完后准星连续 fbDelay tick 以上落在容差外（漂移把准星带出了目标），
     * 就开始一次小幅修正甩动（终点误差照常按幅度与 floor 抽），这次修正同时抵消当时的漂移（真人看见准星偏了才修，修的是看到的偏差）。
     * 0 = 不修正（只有偏差超过 throwDeg 才甩），B1b 原写法。
     * steady —— 没有要跟的目标（走路看路、站着环顾）：不加 OU 漂移、已有的漂移按 θ 衰减。漂移模拟的是跟着目标拖鼠标的手抖，鼠标不动时没有它
     */
    public float[] step(float curYaw, float curPitch, float desYaw, float desPitch, double tolDeg, boolean steady) {
        return step(curYaw, curPitch, desYaw, desPitch, tolDeg, steady, null);
    }

    /**
     * 同上，另带 box：目标碰撞箱在屏幕上的范围（相对目标朝向，F6c）。给了时视觉修正的"准星在目标外"按箱子判，不再按以目标朝向为圆心、
     * 半径 tolDeg 的圆（瞄点贴着箱子边时圆一侧伸出箱子外）；tolDeg 仍决定跟踪漂移的大小。null = 按圆（改前写法）
     */
    public float[] step(float curYaw, float curPitch, float desYaw, float desPitch, double tolDeg, boolean steady, io.github.noncontextual.playerecho.brain.core.Aim.Box box) {
        threw = false;
        if (hand != null && box != null && !steady && Math.abs(desPitch) < POLE_PITCH) {
            k = n;
            errYaw = errPitch = floorYaw = ouYaw = ouPitch = off = 0;
            lastDesYaw = lastDesPitch = Double.NaN;
            double[] v = hand.step(curYaw, curPitch, desYaw, desPitch, box, lastYaw, lastPitch);
            return turn(curYaw, curPitch, v[0], v[1]);
        }
        if (hand != null) hand.stop();
        // 有一端在头顶正上 / 正下附近（≥ POLE_PITCH）时按看上去的角距离计划（AC-ELY-3）：c = 偏航差看上去占几成，
        // 按偏航度数计划会把 30° 偏航（看上去 3°）当成大甩动、终点误差摊到俯仰上，头就顶在 ±90° 不动。别处 c = 1，逐位不变
        // steady（看固定方向：搭路的面、看路）不压：没有"目标在屏幕上多远"的感知问题，压了反而把漂移 / 终点误差按 1 / c 放大到偏航上
        // （0.8.0 part 9：俯仰 80° 搭路时 c ≈ 0.17，偏航漂到 ±40°，按键按目标偏航量化、实际朝向偏开，前方危险判定把按键吃掉，档 1 搭路慢、间隔断拍）
        double c = !steady && Math.max(Math.abs(curPitch), Math.abs(desPitch)) >= POLE_PITCH
                ? Math.max(0.1, seenPart(curYaw, curPitch, desYaw, desPitch)) : 1;
        double dy = Angles.wrap(desYaw - curYaw) * c, dp = desPitch - curPitch;
        double dist = Math.hypot(dy, dp);
        // OU 漂移：均值回复 θ，稳态标准差 ouDeg
        double keep = 1 - p.ouTheta();
        // 瞄着有大小的目标时，跟踪误差随目标大小缩放（Fitts 的有效宽度：误差标准差约为目标宽度的一个固定比例），不超过本档的 ouDeg
        double sd = tolDeg > 0 ? Math.min(p.ouDeg(), FITTS_K * tolDeg) : p.ouDeg();
        double kick = steady ? 0 : sd * Math.sqrt(Math.max(0, 1 - keep * keep));
        ouYaw = ouYaw * keep + kick * rng.nextGaussian();
        ouPitch = ouPitch * keep + kick * rng.nextGaussian();
        boolean moving = k < n;
        // F6a 平滑追踪：目标在动、我在跟时，进行中的甩动按新方向续上（不中止重来）；偏差 ≤ PURSUIT_ERR 时每 tick 增益不低于 pursuitGain。
        // 改前持续转动的目标（≥ 6° / tick）下偏差一超计划就中止、新甩动按最小加加速度曲线从慢起步，58–77% 的 tick 在甩动里却追不上
        boolean pursuit = false;
        if (p.pursuitGain() > 0 && !steady) {
            if (!Double.isNaN(lastDesYaw)) {
                double moved = Math.hypot(Angles.wrap(desYaw - lastDesYaw), desPitch - lastDesPitch);
                pursuit = moved > PURSUIT_MIN && moved <= PURSUIT_MAX;
            }
            lastDesYaw = desYaw;
            lastDesPitch = desPitch;
        } else lastDesYaw = lastDesPitch = Double.NaN;
        // 主运动中目标被甩开（换目标、对手绕到身后）：剩余超出计划太多就从当前位置重新计划，不让旧计划以过快的速度追
        if (moving && !pursuit && dist > (1 - s((double) k / n)) * amp + p.throwDeg()) moving = false;
        boolean outside = box == null ? dist > tolDeg : !box.contains(Angles.wrap(curYaw - desYaw), curPitch - desPitch);
        off = !moving && tolDeg > 0 && outside ? off + 1 : 0;
        if (!moving && (dist > p.throwDeg() || off > p.fbDelay())) {
            if (dist <= p.throwDeg()) {
                // 视觉修正：看到的偏差就是 dist，漂移并入这次修正
                ouYaw = 0;
                ouPitch = 0;
            }
            plan(dy, dp, dist);
            off = 0;
            moving = true;
        }
        // OU 漂移与终点误差底噪是手的抖动，量纲是鼠标计数 = 偏航度数（原版鼠标 dx → 偏航，与俯仰无关）：乘 c 抵掉下面的 1 / c，
        // 头顶附近不放大（0.8.0 part 12：c ≈ 0.1 时偏航抖 10 倍，助跑风弹跳按 W 的方向跟着偏，ac_p2_fix_windjump_drift / ac_m3_windjump_timing 回归）
        double ry = c == 1 ? dy + errYaw + ouYaw : dy + (errYaw - floorYaw) + (floorYaw + ouYaw) * c, rp = dp + errPitch + ouPitch;
        double g;
        if (moving) {
            double s0 = s((double) k / n), s1 = s((double) (k + 1) / n);
            g = s0 >= 1 ? 1 : (s1 - s0) / (1 - s0);
            if (pursuit && dist <= PURSUIT_ERR) g = Math.max(g, p.pursuitGain());
            k++;
        } else {
            double decay = Math.exp(-1 / Math.max(0.1, p.tau()));
            errYaw *= decay;
            floorYaw *= decay;
            errPitch *= decay;
            g = pursuit && dist <= PURSUIT_ERR ? Math.max(p.trackGain(), p.pursuitGain()) : p.trackGain();
        }
        return turn(curYaw, curPitch, ry * g / c, rp * g);
    }

    /** 偏航差有几成是看得见的：和俯仰差合起来正好等于两个朝向的夹角 */
    private static double seenPart(double curYaw, double curPitch, double desYaw, double desPitch) {
        double dy = Angles.absDiff(desYaw, curYaw), dp = desPitch - curPitch;
        if (dy < 1) return Math.sqrt(Math.max(0, Math.cos(Math.toRadians(curPitch)) * Math.cos(Math.toRadians(desPitch))));
        double seen = Angles.between(curYaw, curPitch, desYaw, desPitch);
        return Math.min(1, Math.sqrt(Math.max(0, seen * seen - dp * dp)) / dy);
    }

    /** 按灵敏度步长转，余数留到下一 tick */
    private float[] turn(float curYaw, float curPitch, double dYaw, double dPitch) {
        double stepYaw = dYaw + restYaw, stepPitch = dPitch + restPitch;
        double qy = quantize(stepYaw), qp = quantize(stepPitch);
        restYaw = stepYaw - qy;
        restPitch = stepPitch - qp;
        lastYaw = qy;
        lastPitch = qp;
        float pitch = (float) Math.max(-90, Math.min(90, curPitch + qp));
        if (pitch == 90f || pitch == -90f) restPitch = 0;
        return new float[]{(float) (curYaw + qy), pitch};
    }

    private void plan(double dy, double dp, double dist) {
        amp = dist;
        n = Math.max(1, (int) Math.round(p.speed() * (p.a() + p.b() * Math.log(1 + dist / p.w()) / Math.log(2))));
        k = 0;
        // 反馈框不含当前瞄点时也可能请求零幅修正；零向量没有沿 / 横方向，不能把 NaN 留进量化余数。
        double ux = dist > 0 ? dy / dist : 0, uy = dist > 0 ? dp / dist : 0;
        double along = p.over() * dist + p.sdAlong() * dist * rng.nextGaussian();
        double cross = p.sdCross() * dist * rng.nextGaussian();
        floorYaw = p.floor() * rng.nextGaussian();
        errYaw = along * ux - cross * uy + floorYaw;
        errPitch = along * uy + cross * ux + p.floor() * rng.nextGaussian();
        threw = true;
    }

    private double quantize(double v) {
        return p.quantum() <= 0 ? v : Math.round(v / p.quantum()) * p.quantum();
    }

    static final double POLE_PITCH = 75, POLE_YAW = 10;

    /**
     * 目标在头顶正上 / 正下附近时的偏航（AC-ELY-3）：从点换算的偏航在俯仰贴 ±90° 时是退化值（眼睛在碰撞箱水平投影内时 atan2(0, 0)），
     * 当成转身甩动会把幅度误差摊到俯仰上。沿当前偏航的竖直大圆上取离目标方向最近的俯仰（偏航差 ≥ 90° 时是 ±90°），
     * 与目标方向的夹角 ≤ max(0.5°, 0.5 × 角半径) 就保持当前偏航、只转俯仰；否则原样返回。俯仰正 = 低头
     */
    public static float[] nearPole(float curYaw, float desYaw, float desPitch, double tolDeg) {
        double dy = Angles.wrap(desYaw - curYaw);
        if (Math.abs(desPitch) < POLE_PITCH || Math.abs(dy) < POLE_YAW) return new float[]{desYaw, desPitch};
        double pt = Math.toRadians(desPitch), cd = Math.cos(Math.toRadians(dy));
        double p = Math.atan2(Math.sin(pt), Math.cos(pt) * cd);
        if (Math.abs(p) > Math.PI / 2) p = Math.copySign(Math.PI / 2, pt);
        double dot = Math.cos(p) * Math.cos(pt) * cd + Math.sin(p) * Math.sin(pt);
        double off = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot))));
        if (off > Math.max(0.5, 0.5 * tolDeg)) return new float[]{desYaw, desPitch};
        return new float[]{curYaw, (float) Math.toDegrees(p)};
    }

    /** 最小加加速度位置曲线 s(τ) = 10τ³ − 15τ⁴ + 6τ⁵，τ 截断到 [0, 1] */
    static double s(double t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * t * (10 - 15 * t + 6 * t * t);
    }

    /** 上一次 step 开始了一次甩动（测试与统计用） */
    public boolean threw() {
        return threw;
    }

    /** 这一份是不是按完全体建的（进出完全体要重建） */
    public boolean perfect() {
        return p.speed() <= 0;
    }

    /** 还在主运动中 */
    public boolean moving() {
        return k < n;
    }

    /** 当前终点误差（度，yaw / pitch） */
    public double errorYaw() {
        return errYaw;
    }

    /** 转 angleDeg 度，ticks tick 之后大约还差几度（均方根）；瞄得比手的底噪还细时，视觉修正隔几 tick 就把底噪加回来，所以不会一直变小 */
    public double left(double angleDeg, int ticks) {
        if (ticks <= 0) return angleDeg;
        double rest = p.floor() * Math.sqrt(2 * (2 + Math.exp(-2 / Math.max(0.1, p.tau()))) / 3);
        if (angleDeg <= p.throwDeg())
            return Math.hypot(angleDeg * Math.pow(1 - p.trackGain(), ticks), rest * Math.sqrt(Math.min(1, ticks / (p.fbDelay() + 1.0))));
        int turn = turnTicks(angleDeg);
        double miss = Math.sqrt(angleDeg * angleDeg * (p.over() * p.over() + p.sdAlong() * p.sdAlong() + p.sdCross() * p.sdCross())
                + 2 * p.floor() * p.floor());
        if (ticks >= turn) return Math.max(miss * Math.exp(Math.min(0, turn + 1 - ticks) / Math.max(0.1, p.tau())), rest);
        double done = s((double) ticks / turn);
        return Math.hypot(angleDeg * (1 - done), miss * done);
    }

    /** 按本模型的参数估计从 from 转到 to 要几 tick：主运动时长 */
    public int turnTicks(double angleDeg) {
        if (angleDeg <= p.throwDeg()) return 1;
        return Math.max(1, (int) Math.round(p.speed() * (p.a() + p.b() * Math.log(1 + angleDeg / p.w()) / Math.log(2))));
    }
}
