package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.FallModel;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 后果检查（MoveGuard，end_campaign §2.0）的 Minecraft 适配：碰撞箱用方块真实的碰撞形状（按这名兵的 ShapeContext，粉雪 / 脚手架照原版），
 * 没加载的区块当整块；危险 / 水 / 减伤落点照寻路网格（McBlockGrid）的分类，与 Moves.danger、跳下规则同一张表。
 * 一次检查（几组键的推演）共用一份按坐标的形状缓存
 */
public final class GuardWorld implements MoveGuard.World {
    private static final double[][] FULL = {{0, 0, 0, 1, 1, 1}};
    private final ServerLevel w;
    private final McBlockGrid g;
    private final CollisionContext ctx;
    private final double bottom;
    private final Long2ObjectOpenHashMap<double[][]> shapes = new Long2ObjectOpenHashMap<>();
    private final BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();

    public GuardWorld(ServerPlayer p, McBlockGrid g) {
        this.w = p.level();
        this.g = g;
        this.ctx = CollisionContext.of(p);
        this.bottom = VoidZones.bottom(w, p.getX(), p.getZ());
    }

    @Override
    public void boxes(double x0, double y0, double z0, double x1, double y1, double z1, List<double[]> out) {
        int bx0 = Mth.floor(x0 - 1e-7) - 1, bx1 = Mth.floor(x1 + 1e-7) + 1;
        int by0 = Mth.floor(y0 - 1e-7) - 1, by1 = Mth.floor(y1 + 1e-7) + 1;
        int bz0 = Mth.floor(z0 - 1e-7) - 1, bz1 = Mth.floor(z1 + 1e-7) + 1;
        for (int x = bx0; x <= bx1; x++) for (int z = bz0; z <= bz1; z++) for (int y = by0; y <= by1; y++) {
            for (double[] b : shape(x, y, z)) {
                double ax = x + b[0], ay = y + b[1], az = z + b[2], cx = x + b[3], cy = y + b[4], cz = z + b[5];
                if (cx < x0 || ax > x1 || cy < y0 || ay > y1 || cz < z0 || az > z1) continue;
                out.add(new double[]{ax, ay, az, cx, cy, cz});
            }
        }
    }

    private double[][] shape(int x, int y, int z) {
        if (y < w.getMinY() || y > w.getMaxY()) return new double[0][];
        long key = BlockPos.asLong(x, y, z);
        double[][] s = shapes.get(key);
        if (s != null) return s;
        LevelChunk chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) {
            s = FULL;
        } else {
            BlockState st = chunk.getBlockState(m.set(x, y, z));
            VoxelShape v = st.isAir() ? null : st.getCollisionShape(w, m, ctx);
            if (v == null || v.isEmpty()) {
                s = new double[0][];
            } else {
                List<AABB> bs = v.toAabbs();
                s = new double[bs.size()][];
                for (int i = 0; i < bs.size(); i++) {
                    AABB b = bs.get(i);
                    s[i] = new double[]{b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ};
                }
            }
        }
        shapes.put(key, s);
        return s;
    }

    @Override
    public double slip(int x, int y, int z) {
        BlockState st = w.getBlockState(m.set(x, y, z));
        return st.isAir() ? MoveGuard.SLIP : st.getBlock().getFriction();
    }

    @Override
    public boolean danger(int x, int y, int z) {
        return Cell.has(g.cell(x, y, z), Cell.AVOID);
    }

    @Override
    public boolean portal(int x, int y, int z) {
        return g.openPortal(x, y, z);
    }

    @Override
    public boolean climbable(int x, int y, int z) {
        return Cell.has(g.cell(x, y, z), Cell.CLIMB);
    }

    @Override
    public boolean water(int x, int y, int z) {
        return Cell.has(g.cell(x, y, z), Cell.WATER);
    }

    @Override
    public boolean cushion(int x, int y, int z) {
        return g.landing(x, y, z) != FallModel.Landing.NORMAL;
    }

    @Override
    public double bottom() {
        return bottom;
    }

    /**
     * 性能门（§2.0）：脚下这层、水平 r 格内有不安全落点——某一列往下 maxFall 格内没有可站面 / 水（虚空、高落差），或脚下一层到头那层有危险格。
     * 没有就不推演
     */
    public static boolean unsafeNear(McBlockGrid g, double px, double py, double pz, int r, int maxFall) {
        int bx = Mth.floor(px), by = Mth.floor(py + 0.01), bz = Mth.floor(pz);
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            int x = bx + dx, z = bz + dz;
            if (Cell.has(g.cell(x, by - 1, z) | g.cell(x, by, z) | g.cell(x, by + 1, z), Cell.AVOID)) return true;
            if (!Cell.feet(g.cell(x, by, z))) continue;
            boolean ground = false;
            for (int k = 0; k <= maxFall && !ground; k++) {
                int c = g.cell(x, by - k, z);
                ground = Cell.has(c, Cell.WATER) || Moves.standable(g, x, by - k, z) || !Cell.feet(c) && k > 0;
            }
            if (!ground) return true;
        }
        return false;
    }
}
