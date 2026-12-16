package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.CellKey;
import io.github.noncontextual.playerecho.brain.core.Ceiling;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/** W3 I8 宿主半：Ceiling.at 的按格缓存（每兵一份，TTL 个 tick 整张丢） */
public final class CeilingCache implements Ceiling {
    static final int TTL = 20, SCAN = 4, LIMIT = 64;
    private final Supplier<ServerPlayer> player;
    private final Long2DoubleOpenHashMap cells = new Long2DoubleOpenHashMap();
    private long epoch = Long.MIN_VALUE;
    private Level world;
    /** GameTest：读方块状态的次数 */
    public int blockReads;

    public CeilingCache(Supplier<ServerPlayer> player) {
        this.player = player;
    }

    @Override
    public double at(int x, int y, int z) {
        ServerPlayer p = player.get();
        if (p == null) return Double.POSITIVE_INFINITY;
        Level w = p.level();
        long now = w.getGameTime();
        if (w != world || now - epoch >= TTL || cells.size() >= LIMIT) {
            cells.clear();
            world = w;
            epoch = now;
        }
        long k = CellKey.pack(x, y, z);
        if (cells.containsKey(k)) return cells.get(k);
        double top = Double.POSITIVE_INFINITY;
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int dy = 1; dy <= SCAN; dy++) {
            at.set(x, y + dy, z);
            if (!w.hasChunk(x >> 4, z >> 4)) break;
            blockReads++;
            var shape = w.getBlockState(at).getCollisionShape(w, at);
            if (!shape.isEmpty()) {
                top = y + dy + shape.min(Direction.Axis.Y);
                break;
            }
        }
        cells.put(k, top);
        return top;
    }
}
