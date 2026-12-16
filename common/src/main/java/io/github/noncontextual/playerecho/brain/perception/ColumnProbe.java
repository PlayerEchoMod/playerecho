package io.github.noncontextual.playerecho.brain.perception;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

/** 一列往下第一块（含流体或有碰撞箱）的唯一实现（C2 / C4，COLUMN1212 constraints_audit_1212.md）：这一列头顶没有遮挡时读高度图，有遮挡才逐格扫 */
public final class ColumnProbe {
    private ColumnProbe() {}

    public static final int NONE = Integer.MIN_VALUE;

    /** (x, z) 从 y0 往下到 floor（含）第一块含流体或有碰撞箱的格的 y；区块没载入或到 floor 都没有为 NONE */
    public static int firstBelow(Level w, BlockPos.MutableBlockPos m, int x, int z, int y0, int floor) {
        m.set(x, y0, z);
        if (!w.hasChunkAt(m)) return NONE;
        int top = w.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
        if (top <= y0) return top >= floor ? top : NONE;
        for (int y = y0; y >= floor; y--) {
            m.set(x, y, z);
            if (!w.getFluidState(m).isEmpty() || !w.getBlockState(m).getCollisionShape(w, m).isEmpty()) return y;
        }
        return NONE;
    }
}
