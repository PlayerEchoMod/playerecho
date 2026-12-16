package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.brain.core.BlastCost;

/**
 * 轰炸每辆矿车的瞄点与推迟（design/tnt_friendly_avoid_1210.md §2）：在目标周围 17 个瞄点里按原版离轨运动推落点，
 * 取 BlastCost 净值最大的；最好的也比「再等一 tick」差就推迟，等满 HOLD_MAX 作废。纯计算（单测）
 */
public final class BombardAim {
    private BombardAim() {}

    /** 瞄点：目标本身，3 格、6 格各 8 个方向 */
    static final double[] RINGS = {3, 6};
    public static final double MAX_SHIFT = 6;
    /** 推迟的代价（每 tick，伤害单位）与最长推迟 */
    public static final double HOLD_COST = 0.2;
    public static final int HOLD_MAX = 100;

    static final double[][] OFFSETS = offsets();

    private static double[][] offsets() {
        double[][] o = new double[1 + 8 * RINGS.length][];
        o[0] = new double[]{0, 0};
        int i = 1;
        for (double r : RINGS)
            for (int k = 0; k < 8; k++) {
                double a = k * Math.PI / 4;
                o[i++] = new double[]{r * Math.cos(a), r * Math.sin(a)};
            }
        return o;
    }

    /** 一辆的决定：瞄点（水平）、落点、净值、要不要现在喷 / 作废 */
    public record Choice(double aimX, double aimZ, double landX, double landZ, double value, int index, boolean fire, boolean drop) {}

    /** 推迟 waited tick 的效用 */
    public static double holdValue(int waited) {
        return -HOLD_COST * waited;
    }

    /**
     * from = 喷口，target = 目标点，speed = 设置的水平初速度（auto = 按每个瞄点自动），spreadDeg = 散布角；
     * bodies：xyz / side / n 同 BlastCost.net；waited = 这一辆已推迟的 tick
     */
    public static Choice choose(double fx, double fy, double fz, double tx, double ty, double tz, boolean auto, double speed, double spreadDeg,
                                double[] xyz, int[] side, int n, int waited) {
        double sin = Math.sin(Math.toRadians(spreadDeg));
        double drop = fy - ty;
        double power = TntPlan.maxPower(drop);
        Choice best = null;
        for (int i = 0; i < OFFSETS.length; i++) {
            double ax = tx + OFFSETS[i][0], az = tz + OFFSETS[i][1];
            double dx = ax - fx, dz = az - fz, dist = Math.hypot(dx, dz);
            double ux = dist < 1e-6 ? 1 : dx / dist, uz = dist < 1e-6 ? 0 : dz / dist;
            double v = auto ? TntPlan.autoSpeed(dist, drop, TntPlan.AXIS_CAP) : Math.min(speed, TntPlan.AXIS_CAP);
            double reach = TntPlan.travel(v, drop);
            double lx = fx + ux * reach, lz = fz + uz * reach;
            double value = n == 0 ? 0 : BlastCost.net(lx, ty, lz, power, reach * sin, xyz, side, n);
            if (best == null || value > best.value + 1e-9) best = new Choice(ax, az, lx, lz, value, i, false, false);
        }
        double hold = holdValue(waited);
        boolean fire = best.value >= hold;
        return new Choice(best.aimX, best.aimZ, best.landX, best.landZ, best.value, best.index, fire, !fire && waited >= HOLD_MAX);
    }
}
