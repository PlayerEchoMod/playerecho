package io.github.noncontextual.playerecho.brain.mech;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 原版客户端的推出方块（1.21.11 ClientPlayerEntity.pushOutOfBlocks / wouldCollideAt，tickMovement 在 input.tick() 之后对碰撞箱四个角点
 * x ± 0.35 w、z ± 0.35 w 各调一次，noClip 时不调）。这段只在客户端执行，服务端的玩家没有；Carpet 假人没有客户端，碰撞箱卡进方块后
 * 一直不动（录像 h7o2CT6mRrC2Z ≥ 3,100 tick，AC-STUCK-2）。输入层在 HEAD 照同一顺序调用（疾跑判定之前、travel 之前）。
 */
public final class ClientPush {
    /** 原版推速 */
    public static final double SPEED = 0.1;
    /** 方向顺序与原版数组 {WEST, EAST, NORTH, SOUTH} 一致：dx, dz */
    static final int[][] DIRS = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};

    /** (bx, bz) 这一列在碰撞箱的高度范围里会不会碰撞（原版 wouldCollideAt） */
    public interface Collide {
        boolean at(int bx, int bz);
    }

    private ClientPush() {}

    /**
     * 一次 apply 里按列 (bx, bz) 记 canCollide 的结果，四个角点常落在同几列。
     * 记忆只活一次 apply。L-099（会原地变的输入）：查询框只取 p 的碰撞箱（apply 里只 setVelocity，不动位置和碰撞箱）；canCollide 的 ShapeContext
     * 取潜行、脚底 y、主手物品、摔落距离（粉雪），都不受 setVelocity 影响；世界方块与实体在 apply 中不变。没命中时照旧用本角点的查询
     */
    /** 一次 apply 内的列记忆（4 角点 × 自身 + 4 邻列 ≤ 20 列） */
    static final class Columns implements Collide {
        final int[] xs = new int[20], zs = new int[20];
        final boolean[] hit = new boolean[20];
        int n;
        Collide base;

        Columns with(Collide c) {
            base = c;
            return this;
        }

        @Override
        public boolean at(int bx, int bz) {
            for (int i = 0; i < n; i++) if (xs[i] == bx && zs[i] == bz) return hit[i];
            boolean r = base.at(bx, bz);
            if (n < xs.length) {
                xs[n] = bx;
                zs[n] = bz;
                hit[n++] = r;
            }
            return r;
        }
    }

    /**
     * 角点 (x, z) 所在列会碰撞时，返回推的方向下标（DIRS，离角点最近、且那一侧不碰撞的一侧；距离相等取先出现的）；不用推返回 −1
     */
    public static int direction(double x, double z, Collide c) {
        int bx = floor(x), bz = floor(z);
        if (!c.at(bx, bz)) return -1;
        double dx = x - bx, dz = z - bz;
        int best = -1;
        double min = Double.MAX_VALUE;
        for (int i = 0; i < DIRS.length; i++) {
            int[] d = DIRS[i];
            double g = d[0] != 0 ? dx : dz;
            double h = d[0] + d[1] > 0 ? 1.0 - g : g;
            if (h < min && !c.at(bx + d[0], bz + d[1])) {
                min = h;
                best = i;
            }
        }
        return best;
    }

    /** 对玩家照原版四个角点推一遍（改速度，不改位置）；返回推了几次 */
    public static int apply(Player p) {
        if (p.noPhysics) return 0;
        double w = p.getBbWidth() * 0.35;
        double[][] corners = {{p.getX() - w, p.getZ() + w}, {p.getX() - w, p.getZ() - w}, {p.getX() + w, p.getZ() - w}, {p.getX() + w, p.getZ() + w}};
        int n = 0;
        Columns cols = new Columns();
        for (double[] k : corners) {
            AABB box = p.getBoundingBox();
            Collide raw = (bx, bz) -> p.level().collidesWithSuffocatingBlock(p,
                    new AABB(bx, box.minY, bz, bx + 1.0, box.maxY, bz + 1.0).deflate(1.0E-7));
            int i = direction(k[0], k[1], cols.with(raw));
            if (i < 0) continue;
            Vec3 v = p.getDeltaMovement();
            if (DIRS[i][0] != 0) p.setDeltaMovement(SPEED * DIRS[i][0], v.y, v.z);
            else p.setDeltaMovement(v.x, v.y, SPEED * DIRS[i][1]);
            n++;
        }
        return n;
    }

    /** 碰撞箱（略缩 1e-7）与方块碰撞（卡在方块里） */
    public static boolean overlapping(Player p) {
        return !p.noPhysics && p.level().collidesWithSuffocatingBlock(p, p.getBoundingBox().deflate(1.0E-7));
    }

    static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }
}
