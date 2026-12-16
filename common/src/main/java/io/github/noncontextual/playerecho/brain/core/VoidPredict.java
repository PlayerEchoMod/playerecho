package io.github.noncontextual.playerecho.brain.core;

/**
 * 无输入下落推演（AC-END-1；design/fall_rescue.md §1）：按原版无输入的空中运动逐 tick 往前推（先按当前速度位移，再 vy = (vy − 0.08) × 0.98、水平 × 0.91，
 * LivingEntity.travelMidAir），每一步问宿主"这一步扫过的体积碰没碰到方块"，一直推到落地或脚低于世界底部（虚空）。
 * 不等开始下落：被扫飞时竖直速度向上也照推（作者 10-30 末影龙扫飞）。落点是兵自己看得见的：脚下与身边的方块。
 */
public final class VoidPredict {
    /** 宿主的方块查询：脚在 from、这一 tick 位移 step，身体扫过的体积里有没有碰撞方块 */
    @FunctionalInterface
    public interface Sweep {
        boolean blocked(Vec3 from, Vec3 step);
    }

    public static final int MAX_TICKS = 300;

    /**
     * 推演结果：ticks = 第几次移动着地（落地）或脚低于底部（虚空）；at = 那一刻脚的位置（落地 = 落在面上的高度）；MAX_TICKS 内都没有为 null
     */
    public record Fall(int ticks, boolean isVoid, Vec3 at) {}

    private VoidPredict() {}

    /** 还有几 tick 脚低于 bottom（≥ 1）；先落地或 MAX_TICKS 内到不了返回 −1 */
    public static int ticks(Vec3 pos, Vec3 vel, double bottom, Sweep sweep) {
        Fall f = fall(pos, vel, bottom, sweep);
        return f != null && f.isVoid ? f.ticks : -1;
    }

    /**
     * 一直推到落地或虚空。碰到方块时分三种：往上撞顶（原版竖直速度清零、水平照走）；只是横着撞墙（竖直单走不碰：原版把撞上的水平分量清零、照样往下掉，
     * 原来这里当成落地，贴着平台侧面掉进虚空的判不出）；竖直单走也碰 = 落在面上，二分这一步的竖直位移求着地高度（8 次，误差 ≤ |vy| / 256）
     */
    public static Fall fall(Vec3 pos, Vec3 vel, double bottom, Sweep sweep) {
        double x = pos.x(), y = pos.y(), z = pos.z(), vx = vel.x(), vy = vel.y(), vz = vel.z();
        for (int k = 1; k <= MAX_TICKS; k++) {
            Vec3 from = new Vec3(x, y, z);
            if (sweep.blocked(from, new Vec3(vx, vy, vz))) {
                if (vy > 0) {
                    if (!sweep.blocked(from, new Vec3(vx, 0, vz))) vy = 0;
                    else {
                        vx = vz = 0;
                        vy = 0;
                    }
                } else if (sweep.blocked(from, new Vec3(0, vy, 0))) {
                    double lo = 0, hi = 1;
                    for (int i = 0; i < 8; i++) {
                        double mid = (lo + hi) / 2;
                        if (sweep.blocked(from, new Vec3(0, vy * mid, 0))) hi = mid;
                        else lo = mid;
                    }
                    return new Fall(k, false, new Vec3(x, y + vy * lo, z));
                } else if (!sweep.blocked(from, new Vec3(vx, vy, 0))) vz = 0;
                else if (!sweep.blocked(from, new Vec3(0, vy, vz))) vx = 0;
                else vx = vz = 0;
            }
            x += vx;
            y += vy;
            z += vz;
            if (y < bottom) return new Fall(k, true, new Vec3(x, y, z));
            vy = Ballistics.nextFallVy(vy);
            vx *= 0.91;
            vz *= 0.91;
        }
        return null;
    }

    /** 推演 k tick 后的 {位置, 速度}（不查方块） */
    public static Vec3[] after(Vec3 pos, Vec3 vel, int k) {
        double x = pos.x(), y = pos.y(), z = pos.z(), vx = vel.x(), vy = vel.y(), vz = vel.z();
        for (int i = 0; i < k; i++) {
            x += vx;
            y += vy;
            z += vz;
            vy = Ballistics.nextFallVy(vy);
            vx *= 0.91;
            vz *= 0.91;
        }
        return new Vec3[]{new Vec3(x, y, z), new Vec3(vx, vy, vz)};
    }
}
