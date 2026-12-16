package io.github.noncontextual.playerecho.brain.mech;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;

/**
 * 世界直读的「能不能站」两种支撑口径（AG1128 R4，D-T7）。能拿到 McBlockGrid 的地方用 BlockGrid.standable（按支撑高度）；这两个只给不经网格的世界侧调用方。
 * 区块加载检查由调用方做（各自对没加载的处理不同）。另有 StrikeJob.walkable（整面支撑 + 不踩岩浆块 / 火），口径见 AG1128 R4 (d)
 */
public final class StandShape {
    private StandShape() {}

    /** 脚下一格碰撞形状非空（栅栏、墙、半砖都算有东西），脚格、头格碰撞形状为空 */
    public static boolean anySupport(BlockGetter w, BlockPos feet) {
        BlockPos f = feet.below(), h = feet.above();
        return !w.getBlockState(f).getCollisionShape(w, f).isEmpty() && w.getBlockState(feet).getCollisionShape(w, feet).isEmpty()
                && w.getBlockState(h).getCollisionShape(w, h).isEmpty();
    }

    /** 脚下一格顶面完整（isFaceSturdy UP），脚格、头格碰撞形状为空，脚格与脚下一格没有流体 */
    public static boolean fullFace(BlockGetter w, BlockPos feet) {
        BlockPos below = feet.below();
        return sturdyFloor(w, feet) && w.getBlockState(feet).getCollisionShape(w, feet).isEmpty()
                && w.getBlockState(feet.above()).getCollisionShape(w, feet.above()).isEmpty() && w.getFluidState(feet).isEmpty() && w.getFluidState(below).isEmpty();
    }

    public static boolean sturdyFloor(BlockGetter w, BlockPos feet) {
        BlockPos below = feet.below();
        return w.getBlockState(below).isFaceSturdy(w, below, Direction.UP);
    }
}
