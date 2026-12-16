package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.MoveGuard;

/**
 * 直线走（Navigator 直走段）时前方一级台阶的提前起跳（research/airborne）。原先直走段不看台阶，撞上台阶正面才由「撞墙就跳」起跳：
 * 原版撞墙停疾跑、该方向速度清零，于是从近乎静止、不疾跑地跳上去（录像里兵「腾空不疾跑」的一大类：起跳水平速度 &lt; 0.12 格 / tick、落在高一格）。
 * 真人跑向台阶会在撞上之前起跳。这里按原版运动学算：起跳后脚高过台阶顶之前的水平位移 + 再等一 tick 的地面位移，身体前沿离台阶正面不到这么远就跳。
 * 地面摩擦按石头（0.6 × 0.91 = 0.546，同 BodySweep）
 */
public final class StepUp {
    /** 往前看多远（格，身体前沿起算）：疾跑跳满速时需要约 1.1 格 */
    static final double REACH = 1.6, STEP_S = 0.05;
    /** 原版自动迈上的高度：不到这个高度不用跳 */
    static final double AUTO_STEP = 0.6;
    /** 普通跳的顶点（Moves.stepUp 同一口径） */
    static final double APEX = 1.2522;
    static final double AIR_WALK = 0.02, AIR_SPRINT = 0.026;

    private StepUp() {}

    /**
     * 起跳那一 tick 起、脚高过 h 之前的水平位移（格）。u = 沿行进方向的水平速度（上一 tick 摩擦之后，Entity.getVelocity）；sprint = 疾跑跳（+0.2）。
     * 原版每 tick 先结算竖直再结算水平，所以脚高到 h 的那一 tick 的水平位移不算。跳不到 h 返回 +∞
     */
    public static double runBelow(double u, boolean sprint, double h) {
        double vy = MoveGuard.JUMP, y = 0, run = 0;
        double d = u + (sprint ? MoveGuard.SPRINT_JUMP : 0) + BodySweep.INPUT * (sprint ? BodySweep.SPRINT : BodySweep.WALK);
        for (int t = 1; t <= 12; t++) {
            if (t > 1) d = d * (t == 2 ? BodySweep.FRICTION : MoveGuard.DRAG_XZ) + BodySweep.INPUT * (sprint ? AIR_SPRINT : AIR_WALK);
            y += vy;
            vy = (vy - MoveGuard.GRAVITY) * MoveGuard.DRAG_Y;
            if (y >= h) return run;
            if (vy < 0) return Double.POSITIVE_INFINITY;
            run += d;
        }
        return Double.POSITIVE_INFINITY;
    }

    /** 不跳、再走一 tick 的地面位移 */
    static double groundStep(double u, boolean sprint) {
        return u + BodySweep.INPUT * (sprint ? BodySweep.SPRINT : BodySweep.WALK);
    }

    /**
     * 这一 tick 该不该为前方台阶起跳（调用方保证着地、不在水里）。(px, py, pz) 脚的位置；(dx, dz) 行进方向；u = 沿该方向的水平速度；
     * destDist = 离目的地的水平距离（目的地在台阶跟前就不跳）。台阶 = 沿身体中线往前第一个脚挡住的格，顶面比脚高 (0.6, 1.2522]，上面站得住；
     * 起跳处到台阶之间头顶第二格（跳起来头到的高度）要空
     */
    public static boolean jumpNow(BlockGrid g, double px, double py, double pz, double dx, double dz, double u, boolean sprint, double destDist) {
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return false;
        double ux = dx / len, uz = dz / len;
        int y0 = (int) Math.floor(py + 0.01);
        int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
        if (!Cell.head(g.cell(cx, y0 + 2, cz))) return false;
        for (double s = 0; s <= REACH; s += STEP_S) {
            int x = (int) Math.floor(px + ux * (s + MoveGuard.HALF)), z = (int) Math.floor(pz + uz * (s + MoveGuard.HALF));
            if (x == cx && z == cz) continue;
            int feet = g.cell(x, y0, z);
            if (Cell.feet(feet) && !Cell.has(feet, Cell.LOW)) {
                // 中间格：跳起来头要过得去
                if (!Cell.head(g.cell(x, y0 + 2, z))) return false;
                cx = x;
                cz = z;
                continue;
            }
            double h = g.standY(x, Cell.has(feet, Cell.LOW) ? y0 : y0 + 1, z) - py;
            if (h <= AUTO_STEP || h > APEX + 1e-6) return false;
            if (!Moves.standable(g, x, Cell.has(feet, Cell.LOW) ? y0 : y0 + 1, z) || Moves.danger(g, x, y0 + 1, z)) return false;
            if (destDist <= s + MoveGuard.HALF) return false;
            return s <= runBelow(Math.max(0, u), sprint, h) + groundStep(Math.max(0, u), sprint);
        }
        return false;
    }
}
