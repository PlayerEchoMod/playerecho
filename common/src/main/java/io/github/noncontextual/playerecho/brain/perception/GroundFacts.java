package io.github.noncontextual.playerecho.brain.perception;

import net.minecraft.server.level.ServerPlayer;

/** 脚边读数：边缘、岩浆、落空 */
final class GroundFacts {
    private GroundFacts() {}

    /** chase_utility §5：对手身后地形的刷新间隔、只在这么近时探、探点步长与点数、落地掉血的落差（格）、量落差最多往下读几格 */
    static final int EDGE_EVERY = 4, EDGE_STEPS = 10, EDGE_DROP = 4, EDGE_DEEP = 32;
    static final double EDGE_NEAR = 6, EDGE_STEP = 0.5, EDGE_HALF = 0.3;
    /**
     * 沿 兵→对手 的水平方向从对手脚下往外取点（同一列只看一次），每列从对手脚那一层往下读方块：头那一层有碰撞 = 墙，停；
     * 往下 EDGE_DROP 格内有碰撞方块 = 有地面；都没有 = 会摔，再往下最多 EDGE_DEEP 格量落差（到世界底 = 虚空），岩浆 = 致命。
     * 第一列会摔的写进 pushEdge / pushDrop。CH1129 第一版用高度图，被测试框的屏障顶、树叶、洞顶挡住，从没报过边（§9b）
     */
    record Edge(double x, double z, double drop, boolean wall) {
        static final Edge NONE = new Edge(0, 0, Double.POSITIVE_INFINITY, false);

        /** REACH1226 */
        double distance(double dx, double dz, double length, double tx, double tz) {
            if (this == NONE || length == 0) return Double.POSITIVE_INFINITY;
            double side = Math.abs((x - tx) * dz - (z - tz) * dx) / length;
            double forward = ((x - tx) * dx + (z - tz) * dz) / length;
            return side > EDGE_HALF || forward < -EDGE_HALF ? Double.POSITIVE_INFINITY : Math.max(0, forward);
        }
    }

    static Edge pushEdge(WorldTape.Frame f, ServerPlayer p) {
        double ux = f.x - p.getX(), uz = f.z - p.getZ(), h = Math.hypot(ux, uz);
        if (h < 1e-6) return Edge.NONE;
        ux /= h;
        uz /= h;
        var w = p.level();
        int fy = (int) Math.floor(f.y + 1e-6), lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
        net.minecraft.core.BlockPos.MutableBlockPos q = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int i = 1; i <= EDGE_STEPS; i++) {
            double d = i * EDGE_STEP;
            int bx = (int) Math.floor(f.x + ux * d), bz = (int) Math.floor(f.z + uz * d);
            if (bx == lastX && bz == lastZ) continue;
            lastX = bx;
            lastZ = bz;
            if (SnapshotBuilder.solid(w, q.set(bx, fy + 1, bz))) {
                double stop = Math.max(0, d - EDGE_STEP / 2 - EDGE_HALF);
                return new Edge(f.x + ux * stop, f.z + uz * stop, 0, true);
            }
            if (SnapshotBuilder.solid(w, q.set(bx, fy, bz))) continue;
            int floor = -1;
            for (int dy = 1; dy <= EDGE_DEEP; dy++) {
                q.set(bx, fy - dy, bz);
                if (q.getY() < w.getMinY()) break;
                if (w.getFluidState(q).is(net.minecraft.tags.FluidTags.LAVA)) {
                    floor = Integer.MAX_VALUE;
                    break;
                }
                if (SnapshotBuilder.solid(w, q)) {
                    floor = dy;
                    break;
                }
            }
            if (floor != -1 && floor != Integer.MAX_VALUE && floor - 1 < EDGE_DROP) continue;
            double beyond = d - EDGE_STEP / 2 + EDGE_HALF;
            return new Edge(f.x + ux * beyond, f.z + uz * beyond,
                    floor == -1 || floor == Integer.MAX_VALUE ? Double.POSITIVE_INFINITY : floor - 1, false);
        }
        return Edge.NONE;
    }

    static final int LAVA_BELOW_SCAN = 64;
}
