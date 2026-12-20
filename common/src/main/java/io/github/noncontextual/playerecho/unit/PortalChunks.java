package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;

/**
 * Bot 走原版下界门前先把目的地区块异步加载好（docs/design/perf_1219.md B1）。
 * 原版找门、造门都在服务端线程上等区块生成，一次可达 1.6 s
 */
public final class PortalChunks {
    /** 原版造门在落点 16 格内找位置，跨到的区块不出这个半径 */
    private static final int RADIUS = 2;

    private PortalChunks() {}

    /** true = 还没加载好，这一 tick 先不传送；人留在门里，下一 tick 再问 */
    public static boolean loading(ServerLevel from, Entity e) {
        ServerLevel to = from.getServer().getLevel(WorldScope.is(from, Level.NETHER) ? Level.OVERWORLD : Level.NETHER);
        if (to == null) return false;
        double scale = DimensionType.getTeleportationScale(from.dimensionType(), to.dimensionType());
        BlockPos at = to.getWorldBorder().clampToBounds(e.getX() * scale, e.getY(), e.getZ() * scale);
        ChunkPos centre = new ChunkPos(at);
        boolean ready = true;
        for (int x = -RADIUS; x <= RADIUS && ready; x++)
            for (int z = -RADIUS; z <= RADIUS && ready; z++)
                ready = to.getChunkSource().getChunkNow(centre.x + x, centre.z + z) != null;
        if (ready) return false;
        to.getChunkSource().addTicketWithRadius(TicketType.PORTAL, centre, RADIUS);
        e.setPortalCooldown(0);
        return true;
    }
}
