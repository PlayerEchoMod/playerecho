package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 被打飞的人落在哪一格（design/web_play.md §5 W-A）：按原版无输入的空中运动逐 tick 往前推（先按速度位移，再 vy = (vy − 0.08) × 0.98、水平 × 0.91，
 * LivingEntity.travelMidAir，同 VoidPredict），脚的高度降到脚下那一列的地面就算落地。输入是看到的那一帧的位置与差分速度（视图延迟那一帧，兵只用看得见的），
 * 推出来的落地 tick 从那一帧算起。地面 = 这一列从当时脚的格往下第一个「脚能站、下面是地」的格（BlockGrid.standable）。纯计算，不读世界以外的东西
 */
public final class WebPredict {
    /** 推演最多多少 tick（击退落地一般 8–14 tick；超了按没落地） */
    public static final int MAX_TICKS = 40;
    /** 往下找地面最多几格 */
    static final int DOWN = 6;

    /** 一次落地：脚的位置、落地那一格（脚所在的方块格）、从那一帧起第几 tick 落地 */
    public record Landing(Vec3 feet, int x, int y, int z, int ticks) {}

    private WebPredict() {}

    /**
     * pos / vel = 看到的那一帧的脚与每 tick 位移；onGround = 那一帧在地上（在地上且竖直速度不向上 = 已经落地，落点就是当前格）。
     * 地面查不到（悬崖外、虚空）或 MAX_TICKS 内没落地返回 null
     */
    public static Landing land(Vec3 pos, Vec3 vel, boolean onGround, BlockGrid g) {
        if (g == null) return null;
        double x = pos.x(), y = pos.y(), z = pos.z(), vx = vel.x(), vy = vel.y(), vz = vel.z();
        if (onGround && vy <= 0.01) return at(x, y, z, 0, g);
        for (int k = 1; k <= MAX_TICKS; k++) {
            double nx = x + vx, ny = y + vy, nz = z + vz;
            if (vy <= 0) {
                double floor = ground(nx, y, nz, g);
                if (!Double.isNaN(floor) && ny <= floor) return at(nx, floor, nz, k, g);
            }
            // 水平撞墙：脚的格或头的格不能进去 → 水平速度清零（原版碰撞把那一轴的位移截掉）
            int fx = (int) Math.floor(nx), fz = (int) Math.floor(nz), fy = (int) Math.floor(y + 0.01);
            if (!Cell.feet(g.cell(fx, fy, fz)) || !Cell.head(g.cell(fx, fy + 1, fz))) {
                nx = x;
                nz = z;
                vx = vz = 0;
            }
            x = nx;
            y = ny;
            z = nz;
            vy = Ballistics.nextFallVy(vy);
            vx *= 0.91;
            vz *= 0.91;
        }
        return null;
    }

    /** 脚在 (x, ?, z)、从 fromY 那一格往下第一个能站的格的脚高；没有为 NaN */
    static double ground(double x, double fromY, double z, BlockGrid g) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z), top = (int) Math.floor(fromY + 0.01);
        for (int y = top; y >= top - DOWN; y--) if (g.standable(bx, y, bz)) return g.standY(bx, y, bz);
        return Double.NaN;
    }

    private static Landing at(double x, double y, double z, int k, BlockGrid g) {
        int bx = (int) Math.floor(x), by = (int) Math.floor(y + 0.01), bz = (int) Math.floor(z);
        return new Landing(new Vec3(x, y, z), bx, by, bz, k);
    }
}
