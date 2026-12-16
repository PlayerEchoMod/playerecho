package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.DiveCut;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class StandingSite {
    private StandingSite() {}

    public static Vec3 stand(ServerLevel world, BlockPos floor, ServerPlayer body) {
        return stand(world, floor, body, true);
    }

    /** entities = false：只看方块（脚下能站、站立箱空、四周没有危险方块），谁站在上面另算（鞘翅兜底的落点按格算占用，ElytraNet / NetLandingSites） */
    public static Vec3 stand(ServerLevel world, BlockPos floor, ServerPlayer body, boolean entities) {
        Observation o = observe(world, floor, body, entities);
        return o == null ? null : o.feet();
    }

    public record Observation(Vec3 feet, DiveCut.Support support) {}

    /** 和 stand 同一次读取，额外保留真实形状；不增读块或改变站立判据。 */
    public static Observation observe(ServerLevel world, BlockPos floor, ServerPlayer body, boolean entities) {
        if (!world.hasChunkAt(floor) || !world.getWorldBorder().isWithinBounds(floor)
                || floor.getY() < world.getMinY() || floor.getY() + 3 > world.getMaxY()) return null;
        BlockState support = world.getBlockState(floor);
        if (danger(support)) return null;
        var boxes = support.getCollisionShape(world, floor).toAabbs();
        for (AABB shape : boxes) {
            if (shape.minX > .2 || shape.maxX < .8 || shape.minZ > .2 || shape.maxZ < .8) continue;
            Vec3 feet = new Vec3(floor.getX() + .5, floor.getY() + shape.maxY, floor.getZ() + .5);
            AABB box = body.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(feet);
            if (!world.noCollision(body, box) || entities && !world.getEntities(body, box).isEmpty()) continue;
            boolean hazard = false;
            for (BlockPos at : BlockPos.betweenClosed(BlockPos.containing(box.minX - .05, box.minY, box.minZ - .05),
                    BlockPos.containing(box.maxX + .05, box.maxY, box.maxZ + .05)))
                if (danger(world.getBlockState(at))) { hazard = true; break; }
            if (!hazard) return new Observation(feet, LandingSupport.observed(
                    WorldScope.id(world), floor.getX(), floor.getY(), floor.getZ(), boxes));
        }
        return null;
    }

    public static boolean danger(BlockState state) {
        return !state.getFluidState().isEmpty() || state.is(BlockTags.FIRE) || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CACTUS) || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.POINTED_DRIPSTONE) || state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.END_PORTAL);
    }
}
