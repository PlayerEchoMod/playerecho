package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.mech.StandingSite;

import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import io.github.noncontextual.playerecho.brain.core.FlightPlan;
import io.github.noncontextual.playerecho.brain.core.GlideHop;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.HashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;

/**
 * W3 R3 L3：一条短程跳计划的碰撞缓存（同 FlightRoutes.glideClear 的口径：碰撞形状 + 危险方块）。起飞时按计划航线读一次
 * （水平 HOP_SPACE_LATERAL 格内、最低航点下 HOP_SPACE_BELOW 到最高航点上 HOP_SPACE_ABOVE），之后 GlideHop 每 tick 的推演只查缓存；
 * 盒子伸出缓存范围（或碰到未加载区块）才回到世界读一次
 */
public final class FlightSpace implements GlideHop.Clear {
    private static final byte OUT = 0, EMPTY = 1, FULL = 2, PARTIAL = 3, DANGER = 4;
    public final FlightPlan plan;
    private final ServerLevel world;
    private final ServerPlayer player;
    private final int x0, y0, z0, nx, ny, nz;
    private final byte[] cells;
    private final HashMap<Integer, List<AABB>> shapes = new HashMap<>();
    /** 诊断：建缓存读的格数、回到世界读的次数 */
    static long builtCells, fallbacks;

    private FlightSpace(ServerLevel world, ServerPlayer player, FlightPlan plan) {
        this.world = world; this.player = player; this.plan = plan;
        int r = RouteParams.HOP_SPACE_LATERAL;
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (Vec3 p : plan.points()) {
            minX = Math.min(minX, p.x()); minY = Math.min(minY, p.y()); minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x()); maxY = Math.max(maxY, p.y()); maxZ = Math.max(maxZ, p.z());
        }
        x0 = (int) Math.floor(minX) - r; z0 = (int) Math.floor(minZ) - r;
        y0 = Math.max(world.getMinY(), (int) Math.floor(minY) - RouteParams.HOP_SPACE_BELOW);
        int y1 = Math.min(world.getMaxY(), (int) Math.floor(maxY) + RouteParams.HOP_SPACE_ABOVE);
        nx = (int) Math.floor(maxX) + r - x0 + 1; nz = (int) Math.floor(maxZ) + r - z0 + 1; ny = Math.max(0, y1 - y0 + 1);
        cells = new byte[nx * ny * nz];
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int ix = 0; ix < nx; ix++) for (int iz = 0; iz < nz; iz++) {
            double cx = x0 + ix + 0.5, cz = z0 + iz + 0.5;
            if (!near(plan.points(), cx, cz, r + 0.71)) continue;
            at.set(x0 + ix, y0, z0 + iz);
            if (!world.hasChunkAt(at) || !world.getWorldBorder().isWithinBounds(at)) continue;
            for (int iy = 0; iy < ny; iy++) {
                at.setY(y0 + iy);
                var state = world.getBlockState(at);
                builtCells++;
                int i = index(ix, iy, iz);
                if (StandingSite.danger(state)) { cells[i] = DANGER; continue; }
                var shape = state.getCollisionShape(world, at);
                if (shape.isEmpty()) cells[i] = EMPTY;
                else if (shape == Shapes.block()) cells[i] = FULL;
                else { cells[i] = PARTIAL; shapes.put(i, shape.move(at.getX(), at.getY(), at.getZ()).toAabbs()); }
            }
        }
    }

    public static FlightSpace of(ServerPlayer player, FlightPlan plan) {
        return new FlightSpace(player.level(), player, plan);
    }

    private static boolean near(List<Vec3> pts, double x, double z, double r) {
        for (int i = 0; i + 1 < pts.size(); i++) {
            Vec3 a = pts.get(i), b = pts.get(i + 1);
            double dx = b.x() - a.x(), dz = b.z() - a.z(), len2 = dx * dx + dz * dz;
            double t = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((x - a.x()) * dx + (z - a.z()) * dz) / len2));
            if (Math.hypot(x - a.x() - dx * t, z - a.z() - dz * t) <= r) return true;
        }
        return false;
    }

    private int index(int ix, int iy, int iz) {
        return (ix * nz + iz) * ny + iy;
    }

    /** 同 FlightRoutes.glideClear(world, player, from, to, margin) */
    @Override
    public boolean clear(Vec3 from, Vec3 to, double margin) {
        double h = 0.3 + margin;
        AABB box = new AABB(Math.min(from.x(), to.x()) - h, Math.min(from.y(), to.y()) - margin, Math.min(from.z(), to.z()) - h,
                Math.max(from.x(), to.x()) + h, Math.max(from.y(), to.y()) + 0.6 + margin, Math.max(from.z(), to.z()) + h);
        if (box.minY < world.getMinY() || box.maxY > world.getMaxY() || box.getXsize() > 8 || box.getYsize() > 8 || box.getZsize() > 8) return false;
        int ax = (int) Math.floor(box.minX), bx = (int) Math.floor(box.maxX), ay = (int) Math.floor(box.minY), by = (int) Math.floor(box.maxY),
                az = (int) Math.floor(box.minZ), bz = (int) Math.floor(box.maxZ);
        if (ax < x0 || bx >= x0 + nx || ay < y0 || by >= y0 + ny || az < z0 || bz >= z0 + nz) return fallback(from, to, margin);
        boolean blocked = false;
        for (int x = ax; x <= bx; x++) for (int z = az; z <= bz; z++) for (int y = ay; y <= by; y++) {
            int i = index(x - x0, y - y0, z - z0);
            switch (cells[i]) {
                case OUT -> { return fallback(from, to, margin); }
                case DANGER -> { return false; }
                case FULL -> blocked |= box.intersects(x, y, z, x + 1, y + 1, z + 1);
                case PARTIAL -> { for (AABB b : shapes.get(i)) blocked |= box.intersects(b); }
                default -> {}
            }
        }
        return !blocked;
    }

    private boolean fallback(Vec3 from, Vec3 to, double margin) {
        fallbacks++;
        return FlightRoutes.glideClear(world, player, from, to, margin);
    }
}
