package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/**
 * PearlPlan.Terrain 的 Minecraft 一侧（first_principles_1104 S3-2 D3）：珍珠线段按原版投掷物的 COLLIDER 形状、不看液体求交；
 * 能站人 = 脚格、头格碰撞形状为空且脚下一格碰撞形状非空。区块没加载按不能站 / 有方块处理（不往看不见的地方扔）
 */
public final class PearlTerrain implements PearlPlan.Terrain {
    private final Supplier<ServerPlayer> body;

    public PearlTerrain(Supplier<ServerPlayer> body) {
        this.body = body;
    }

    /**
     * 方块同原版 Level.clip（COLLIDER、不看液体）按中心线逐格走；传送门（没有碰撞形状，原版珍珠穿过去换维度）按珍珠盒子扫过整格判（原版
     * checkInsideBlocks 用碰撞箱）：中心线对外扩 PEARL_HALF / 下扩 PEARL_HEIGHT 的门格求交，取两者先到的（BF1128 #1、BF1129 #1）
     */
    @Override
    public PearlPlan.Hit raycast(Vec3 a, Vec3 b) {
        ServerPlayer p = body.get();
        if (p == null) return null;
        Level w = p.level();
        net.minecraft.world.phys.Vec3 from = new net.minecraft.world.phys.Vec3(a.x(), a.y(), a.z()), to = new net.minecraft.world.phys.Vec3(b.x(), b.y(), b.z());
        ClipContext ctx = new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p);
        BlockHitResult solid = BlockGetter.traverseBlocks(from, to, ctx, (c, pos) -> {
            BlockState st = w.getBlockState(pos);
            if (McBlockGrid.portal(st.getBlock())) return null;
            BlockHitResult hit = w.clipWithInteractionOverride(from, to, pos, c.getBlockShape(st, w, pos), st);
            return hit == null || hit.getType() == HitResult.Type.MISS ? null : hit;
        }, c -> null);
        BlockHitResult portal = portalHit(w, from, solid == null ? to : solid.getLocation());
        BlockHitResult hit = portal != null ? portal : solid;
        if (hit == null) return null;
        Direction side = hit.getDirection();
        net.minecraft.world.phys.Vec3 at = hit.getLocation();
        return new PearlPlan.Hit(new Vec3(at.x, at.y, at.z), new Vec3(side.getStepX(), side.getStepY(), side.getStepZ()), portal != null);
    }

    /** 珍珠碰撞箱 0.25 × 0.25（原版 EntityType.ENDER_PEARL），位置在箱底中心 */
    static final double PEARL_HALF = 0.125, PEARL_HEIGHT = 0.25;
    private static final AABB PORTAL_SWEEP = new AABB(-PEARL_HALF, -PEARL_HEIGHT, -PEARL_HALF, 1 + PEARL_HALF, 1, 1 + PEARL_HALF);

    /** from → to 这一段上珍珠盒子最先碰到的门格；门格所在区段的调色板里没有门就不逐格读（C2） */
    private static BlockHitResult portalHit(Level w, net.minecraft.world.phys.Vec3 from, net.minecraft.world.phys.Vec3 to) {
        int x0 = Mth.floor(Math.min(from.x, to.x) - PEARL_HALF), x1 = Mth.floor(Math.max(from.x, to.x) + PEARL_HALF);
        int y0 = Mth.floor(Math.min(from.y, to.y)), y1 = Mth.floor(Math.max(from.y, to.y) + PEARL_HEIGHT);
        int z0 = Mth.floor(Math.min(from.z, to.z) - PEARL_HALF), z1 = Mth.floor(Math.max(from.z, to.z) + PEARL_HALF);
        if (!anyPortalSection(w, x0, y0, z0, x1, y1, z1)) return null;
        BlockHitResult best = null;
        double bestD = Double.POSITIVE_INFINITY;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++)
            for (int y = y0; y <= y1; y++)
                for (int z = z0; z <= z1; z++) {
                    if (!McBlockGrid.portal(w.getBlockState(m.set(x, y, z)).getBlock())) continue;
                    AABB box = PORTAL_SWEEP.move(x, y, z);
                    BlockHitResult h = box.contains(from) ? new BlockHitResult(from, Direction.UP, m.immutable(), true)
                            : AABB.clip(java.util.List.of(PORTAL_SWEEP), from, to, m.immutable());
                    if (h == null || h.getType() == HitResult.Type.MISS) continue;
                    double d = h.getLocation().distanceToSqr(from);
                    if (d < bestD) {
                        bestD = d;
                        best = h;
                    }
                }
        return best;
    }

    private static boolean anyPortalSection(Level w, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++)
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                LevelChunk ch = w.getChunkSource().getChunkNow(cx, cz);
                if (ch == null) continue;
                for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                    int i = ch.getSectionIndexFromSectionY(sy);
                    if (i < 0 || i >= ch.getSectionsCount()) continue;
                    LevelChunkSection sec = ch.getSection(i);
                    if (!sec.hasOnlyAir() && sec.maybeHas(s -> McBlockGrid.portal(s.getBlock()))) return true;
                }
            }
        return false;
    }

    @Override
    public boolean standable(Vec3 feet) {
        ServerPlayer p = body.get();
        if (p == null) return true;
        Level w = p.level();
        BlockPos f = BlockPos.containing(feet.x(), feet.y(), feet.z());
        if (!w.hasChunkAt(f) || !w.hasChunkAt(f.below())) return false;
        return StandShape.anySupport(w, f);
    }

    @Override
    public boolean fits(Vec3 feet, double margin) {
        ServerPlayer p = body.get();
        if (p == null) return false;
        AABB box = p.getDimensions(Pose.STANDING).makeBoundingBox(feet.x(), feet.y(), feet.z())
                .inflate(margin, 0, margin).expandTowards(0, margin, 0);
        return !p.level().getBlockCollisions(p, box).iterator().hasNext();
    }

    /** 落点格或其下一格的流体是岩浆（看得见的方块；区块没加载按是岩浆，不往看不见的地方扔） */
    @Override
    public boolean lava(Vec3 feet) {
        ServerPlayer p = body.get();
        if (p == null) return false;
        Level w = p.level();
        BlockPos f = BlockPos.containing(feet.x(), feet.y(), feet.z());
        if (!w.hasChunkAt(f) || !w.hasChunkAt(f.below())) return true;
        return w.getFluidState(f).is(FluidTags.LAVA) || w.getFluidState(f.below()).is(FluidTags.LAVA);
    }

    /** 脚格或头格是蛛网 */
    @Override
    public boolean web(Vec3 feet) {
        ServerPlayer p = body.get();
        if (p == null) return false;
        Level w = p.level();
        BlockPos f = BlockPos.containing(feet.x(), feet.y(), feet.z());
        return w.getBlockState(f).is(Blocks.COBWEB) || w.getBlockState(f.above()).is(Blocks.COBWEB);
    }
}
