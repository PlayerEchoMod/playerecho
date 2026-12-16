package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.mech.StandingSite;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.PearlLanding;
import java.util.ArrayDeque;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.Blocks;

/**
 * 珍珠落点处的可站区（执行层的精确输入）：落点由选路打分选（TravelIntent，o11_decision_registry #40），这里只把它换成 TravelPearl 认的岸——
 * 从落点沿出手方向往里挪 INSIDE 格（留出原版珍珠散布）找一处能站的，不行依次试落点本身、首领身旁（横向 INSIDE 格）、往回 INSIDE / 2 × INSIDE 格；首领挡在出手线上的不要；连通的 7 × 7（REACH）内安全列为岸。不扫直线、不挑落点
 */
public final class PearlCrossing {
    private PearlCrossing() {}

    /** 落点往岸里挪的格数（原 destination 的 i + 2.5） */
    static final double INSIDE = 2.5;

    /** avoid = 首领脚底（可为 null）：首领站在出手线上（离线 ≤ CLEAR 格）的岸不要，珍珠会打在他身上（候选落点常就是首领那一列） */
    static final double CLEAR = 1.5;
    /**
     * 岸的半宽（格）：TravelPearl.unsafe 沿弹道前后各查约一步、每处加原版散布余量，30 格外平扔时要 ±2.2 格（11-21 ko #2：5 × 5 的岸上解得出却放不了手）。
     * AI 助手 11-21 初值，待 O11 拟合
     */
    static final int REACH = 3;

    static PearlLanding bank(ServerPlayer p, Vec3 at, Vec3 avoid, long revision) {
        var world = p.level();
        double dx = at.x() - p.getX(), dz = at.z() - p.getZ();
        double length = Math.hypot(dx, dz);
        if (length < 1) return null;
        int floorY = (int) Math.floor(at.y() + .01) - 1;
        // 沿出手方向 k 格、横向 w 格：先往岸里、落点本身，再到首领身旁（落点常是首领那一列，正前正后都在出手线上），最后往回
        double ux = dx / length, uz = dz / length;
        for (double[] kw : new double[][]{{INSIDE, 0}, {0, 0}, {0, INSIDE}, {0, -INSIDE}, {INSIDE, INSIDE}, {INSIDE, -INSIDE}, {-INSIDE, 0}, {-2 * INSIDE, 0}}) {
            double k = kw[0], w = kw[1];
            BlockPos inside = BlockPos.containing(at.x() + k * ux - w * uz, floorY, at.z() + k * uz + w * ux);
            var site = StandingSite.observe(world, inside, p, true);
            if (site == null) continue;
            var feet = site.feet();
            Vec3 center = new Vec3(feet.x, feet.y, feet.z);
            if (avoid != null && onLine(p.getX(), p.getZ(), center, avoid)) continue;
            var region = new HashSet<PearlLanding.Cell>();
            var seen = new HashSet<BlockPos>();
            var pending = new ArrayDeque<BlockPos>();
            pending.add(inside);
            while (!pending.isEmpty()) {
                var cell = pending.removeFirst();
                if (Math.abs(cell.getX() - inside.getX()) > REACH || Math.abs(cell.getZ() - inside.getZ()) > REACH
                        || !seen.add(cell) || !safeColumn(p, cell)) continue;
                region.add(new PearlLanding.Cell(cell.getX(), cell.getZ()));
                for (Direction d : Direction.Plane.HORIZONTAL) pending.add(cell.relative(d));
            }
            if (!region.isEmpty()) return new PearlLanding(revision, WorldScope.id(world), center, .8, .6, region);
        }
        return null;
    }

    /** avoid 离「出手点 → 岸」这段的水平距离 ≤ CLEAR */
    static boolean onLine(double x0, double z0, Vec3 to, Vec3 avoid) {
        double dx = to.x() - x0, dz = to.z() - z0, l2 = dx * dx + dz * dz;
        double t = l2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((avoid.x() - x0) * dx + (avoid.z() - z0) * dz) / l2));
        return Math.hypot(x0 + t * dx - avoid.x(), z0 + t * dz - avoid.z()) <= CLEAR;
    }

    private static boolean safeColumn(ServerPlayer p, BlockPos floor) {
        var world = p.level();
        if (!world.hasChunkAt(floor) || !world.getWorldBorder().isWithinBounds(floor)) return false;
        var support = world.getBlockState(floor);
        if (!support.isFaceSturdy(world, floor, Direction.UP) || StandingSite.danger(support)) return false;
        for (BlockPos part : new BlockPos[]{floor.above(),floor.above(2)}) {
            var state = world.getBlockState(part);
            if (StandingSite.danger(state) || state.is(Blocks.COBWEB) || !state.getCollisionShape(world, part).isEmpty()) return false;
        }
        return true;
    }

    public static boolean safeFootprint(ServerPlayer p, Vec3 feet, double margin) {
        if (p == null) return false;
        var box = p.getDimensions(Pose.STANDING).makeBoundingBox(new net.minecraft.world.phys.Vec3(feet.x(),feet.y(),feet.z())).inflate(margin,0,margin);
        int floor = (int)Math.floor(feet.y() + .01) - 1;
        if (Math.abs(floor + 1 - feet.y()) > .1) return false;
        for (int x = (int)Math.floor(box.minX); x <= (int)Math.floor(box.maxX); x++)
            for (int z = (int)Math.floor(box.minZ); z <= (int)Math.floor(box.maxZ); z++)
                if (!safeColumn(p, new BlockPos(x,floor,z))) return false;
        return p.level().noCollision(p, box);
    }
}
