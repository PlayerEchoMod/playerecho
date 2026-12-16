package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;

/**
 * 疾跑跳的水平距离：唯一的来源（O11 D1；原来 Gait.JUMP_REACH 4.5、LedgeGuard.LEAP_REACH 3.5、gait.json「约 4.3 / 4.9」、trailGap「约 4」四处各写一个数，
 * docs/research/o11_change_inventory_1120.md §4 第 4 行）。全部按原版运动学（MoveGuard 的常数，1.21.11 字节码）在类加载时推一遍，平地、按住 W + 疾跑、朝向对准：
 * 起跳 tick 先加跳的 0.2 再加地面输入 0.13 × 0.98、摩擦 0.546；空中每 tick 加 0.026 × 0.98、阻力 0.91；竖直 0.42 起、(vy − 0.08) × 0.98；
 * 落地那一 tick 先竖直碰撞（碰撞箱还在上一 tick 的水平位置）再水平移动。一跳的运动学（leap）与连跳稳态、每格用时定义在 route/Primitives（O11 M6，11-20 移去），这里读。
 */
public final class SprintJump {
    private static final double GROUND = Primitives.RUN_GROUND, FRICTION = Primitives.RUN_FRICTION;
    /** 平地疾跑稳态：每 tick 走的格数、摩擦之后存在实体上的速度（起跳 tick 开头读到的就是它） */
    public static final double RUN = Primitives.RUN, RUN_V = Primitives.RUN_V;
    /** 从平地疾跑起跳、落回同高：落地 tick 末身体中心飞过的水平距离（≈ 3.63） */
    public static final double STEADY;
    /** 一直连跳（每次落地下一 tick 就跳）的稳态：一跳从起跳到下次起跳走的水平距离（≈ 4.27）、落低 1 格时（≈ 4.9）、用的 tick 数（12） */
    public static final double CHAIN = Primitives.CHAIN, CHAIN_DOWN1;
    public static final int CHAIN_TICKS = Primitives.CHAIN_TICKS;
    /** 连跳时每走一格的 tick（跳坑的耗时，Moves.parkour；原来写作 SPRINT / 1.26）：Primitives.SPRINT_JUMP 的别名 */
    public static final double TICKS_PER_CELL = Primitives.SPRINT_JUMP;
    /** 连跳落地后松开按键滑到停的距离（≈ 0.63） */
    public static final double SLIDE;
    /** 不疾跑助跑只跳 1 格坑；平地疾跑起跳最宽 3 格；起跳前一跳刚落地（带着上一跳的速度）最宽 4 格（作者 11-20 录像 #5 空手跳过 2 / 3 / 4 格沟） */
    public static final int MAX_GAP_WALK = 1, MAX_GAP_RUN = 3, MAX_GAP = 4;
    /** 4 格坑要的同高助跑格数（起跳格后面）：助跑跳在离起跳边约 3.3–3.9 格处起跳，再往后一格加速 */
    public static final int RUN_UP4 = 4;
    /** 落地 tick 末身体中心最多越过起跳边多少还算站在边上（MoveGuard.RIM：碰撞箱每边缩 0.1 还要有支撑，起跳闸按它核对） */
    static final double OVER = MoveGuard.HALF - MoveGuard.RIM - 0.05;
    /** 跳坑落点要比刚好擦上对岸多的余量（格） */
    static final double MARGIN = 0.05;

    /** 站着起步（速度 0）离起跳边 d 格时，照 gap4 一路跑跳能不能过 4 格坑：表的范围、步长（格） */
    static final double START_MIN = 4, START_MAX = 10, START_STEP = 0.01;
    private static final boolean[] START_OK;
    /** 退回助跑点时站位的误差（格）：选的起步点前后这么远都要能过 */
    static final double START_TOL = 0.1;

    static {
        STEADY = leap(RUN_V, 0)[1];
        CHAIN_DOWN1 = leap(Primitives.CHAIN_V, 1)[1];
        SLIDE = leap(Primitives.CHAIN_V, 0)[2] / (1 - FRICTION);
        START_OK = new boolean[(int) Math.round((START_MAX - START_MIN) / START_STEP) + 1];
        for (int i = 0; i < START_OK.length; i++) START_OK[i] = crosses(START_MIN + i * START_STEP, 0);
    }

    /** 闭环（照 leap 的运动学当世界）：离起跳边 d、速度 v 起，每个着地 tick 按 gap4 决定，能不能过 4 格坑 */
    static boolean crosses(double d, double v) {
        for (int i = 0; i < 300; i++) {
            Act a = gap4(d, v, true);
            if (a == Act.ABORT) return false;
            if (a == Act.JUMP) {
                double[] j = leap(v, 0);
                if (j[0] + MoveGuard.HALF - d >= MAX_GAP) return true;
                d -= j[1];
                v = j[2];
            } else {
                double u = v + GROUND;
                d -= u;
                v = u * FRICTION;
            }
            if (d < -MoveGuard.HALF) return false;
        }
        return false;
    }

    /**
     * 助跑不够（gap4 = ABORT，常见于直走到了坑边才规划这一跳）时退到哪儿重新起步：离起跳边不超过 maxD、站着起步一路跑跳能过、前后 START_TOL 都能过的最远点；
     * 没有返回 NaN（真作废）
     */
    public static double startFrom(double maxD) {
        int tol = (int) Math.round(START_TOL / START_STEP);
        for (int i = Math.min(START_OK.length - 1 - tol, (int) Math.floor((maxD - START_MIN) / START_STEP)); i >= tol; i--) {
            boolean ok = true;
            for (int k = i - tol; k <= i + tol && ok; k++) ok = START_OK[k];
            if (ok) return START_MIN + i * START_STEP;
        }
        return Double.NaN;
    }

    private SprintJump() {}

    /**
     * 一跳：起跳 tick 开头沿跳的方向的水平速度 v（上一 tick 摩擦之后），落到低 drop 格的平面上。
     * 返回 {竖直碰撞那一 tick 开头的水平距离（碰撞箱这时还在这里，决定落不落在对岸）, 落地 tick 末的水平距离, 落地 tick 末的速度, 用的 tick 数}
     */
    public static double[] leap(double v, double drop) {
        return Primitives.leap(v, drop);
    }

    /** BF1127 G2：跑到起跳格里 along TAKEOFF 处起跳（PathFollow 跳坑分支） */
    static final double TAKEOFF = 0.3;

    /**
     * BF1127 G2：站在起跳格后 runUp 格的格心、速度 0 起步疾跑，到起跳格 along TAKEOFF 处起跳，过 gap 格坑落到高 dy 格的对岸（dy ∈ −1..1）：
     * 返回余量（&lt; 0 = 物理上过不去：落不上，或 dy = 1 时撞在对岸侧面）
     */
    public static double reach(int runUp, int gap, int dy) {
        double need = runUp + TAKEOFF, run = 0, v = 0;
        while (run < need) {
            double u = v + GROUND;
            run += u;
            v = u * FRICTION;
        }
        double c = TAKEOFF - 0.5, u = v + 0.2 + GROUND, y = MoveGuard.JUMP, vy = (MoveGuard.JUMP - MoveGuard.GRAVITY) * MoveGuard.DRAG_Y;
        c += u;
        v = u * FRICTION;
        for (int t = 2; t < 200; t++) {
            if (c + MoveGuard.HALF > gap && y < dy) return -1;
            u = v + Primitives.RUN_AIR;
            if (vy < 0 && y + vy <= dy) return c + MoveGuard.HALF - gap - MARGIN;
            y += vy;
            vy = (vy - MoveGuard.GRAVITY) * MoveGuard.DRAG_Y;
            c += u;
            v = u * MoveGuard.DRAG_XZ;
        }
        return -1;
    }

    /**
     * 现在（着地，离起跳边 d 格、沿跳的方向速度 v）起跳、之后每次落地下一 tick 再跳，能不能跳过 gap 格的同高坑：返回余量（&lt; 0 不行）。
     * 直接跳：落地碰撞那一 tick 碰撞箱前沿过了对岸边 MARGIN。先垫一跳（助跑跳）：落在起跳边内（中心越边不超过 OVER），再从那里直接跳；最多垫 2 跳
     */
    static double plan(double d, double v, int gap) {
        if (d < -OVER) return -1;
        double[] j = leap(v, 0);
        double best = j[0] + MoveGuard.HALF - d - gap - MARGIN;
        for (int hop = 0; hop < 2 && best < 0; hop++) {
            d -= j[1];
            v = j[2];
            if (d < -OVER) break;
            j = leap(v, 0);
            best = Math.min(j[0] + MoveGuard.HALF - d - gap - MARGIN, d + OVER);
        }
        return best;
    }

    public enum Act { RUN, JUMP, ABORT }

    /**
     * 4 格坑的助跑（O11 D1）：平地疾跑起跳不够（落地碰撞时碰撞箱前沿最远到起跳边外 3.34 + 0.3 + 0.3），要先垫一跳、落地下一 tick 带着空中的速度再跳（≈ 3.84–3.96）。
     * 每个着地 tick 判：现在跳（直接跳或垫跳）可行、且不比下一 tick 跳更好（或身上还带着上一跳的速度，晚一拍就被地面摩擦吃掉）→ JUMP；
     * 现在不行但再跑几 tick 有可行的 → RUN；都不行（太近、太慢、没在疾跑）→ ABORT（停在坑边，调用方作废这一步）
     */
    public static Act gap4(double d, double v, boolean sprinting) {
        if (!sprinting) return d > 1.0 ? Act.RUN : Act.ABORT;
        double now = plan(d, v, MAX_GAP);
        double u = v + GROUND, dn = d - u, vn = u * FRICTION;
        if (now >= 0) {
            double next = plan(dn, vn, MAX_GAP);
            return v > RUN_V + 0.02 || next < 0 || now >= next ? Act.JUMP : Act.RUN;
        }
        for (int t = 0; t < 40 && dn >= -OVER; t++) {
            if (plan(dn, vn, MAX_GAP) >= 0) return Act.RUN;
            u = vn + GROUND;
            dn -= u;
            vn = u * FRICTION;
        }
        return Act.ABORT;
    }
}
