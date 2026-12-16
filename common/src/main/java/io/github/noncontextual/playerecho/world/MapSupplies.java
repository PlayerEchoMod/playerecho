package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 已加载区块里的潜影盒 / 末影箱（docs/design/restock_gates_auto_1115.md §四，作者 11-16「补给优先用地图里现成的」）：每个维度 区块号 → 格的集合。
 * 只在方块实体加载 / 卸载、区块卸载事件里改；补给扫描要用时按距离查（{@link #near}），每 Bot 每 tick 的路径上没有它
 */
public final class MapSupplies {
    private MapSupplies() {}

    /** 不在交战时用现成箱子的最远距离（作者 11-16「16 格内」）；查表的半径 */
    public static final double RANGE = io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.MAP_RANGE;
    /** -Dplayerecho.mapSupply=false 关掉（照旧只自己放） */
    public static final boolean ON = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.mapSupply"));

    static final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<LongOpenHashSet>> TABLE = new HashMap<>();

    public static boolean kept(BlockEntity be) {
        return be instanceof ShulkerBoxBlockEntity || be instanceof EnderChestBlockEntity;
    }

    public static void loaded(BlockEntity be, ServerLevel world) {
        if (!kept(be)) return;
        BlockPos pos = be.getBlockPos();
        TABLE.computeIfAbsent(world.dimension(), k -> new Long2ObjectOpenHashMap<>())
                .computeIfAbsent(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4), k -> new LongOpenHashSet()).add(pos.asLong());
    }

    public static void unloaded(BlockEntity be, ServerLevel world) {
        if (kept(be)) remove(world.dimension(), be.getBlockPos().asLong());
    }

    public static void chunkUnloaded(ServerLevel world, int cx, int cz) {
        var dim = TABLE.get(world.dimension());
        if (dim != null) dim.remove(ChunkPos.asLong(cx, cz));
    }

    public static void clear() { TABLE.clear(); }

    private static void remove(ResourceKey<Level> dim, long packed) {
        var chunks = TABLE.get(dim); if (chunks == null) return;
        int x = BlockPos.getX(packed), z = BlockPos.getZ(packed);
        long key = ChunkPos.asLong(x >> 4, z >> 4);
        var set = chunks.get(key); if (set == null) return;
        set.remove(packed);
        if (set.isEmpty()) chunks.remove(key);
    }

    /**
     * from 周围 radius 格内（到格心）表里的格，方块实体还在、还是潜影盒 / 末影箱的；不在了的当场从表里去掉。
     * 代价：圆心外 radius 覆盖的区块桶（16 格 = 3 × 3）逐格算一次距离
     */
    public static List<BlockPos> near(ServerLevel world, Vec3 from, double radius) {
        var chunks = TABLE.get(world.dimension());
        if (chunks == null || chunks.isEmpty()) return List.of();
        List<BlockPos> out = new ArrayList<>();
        List<Long> stale = null;
        double r2 = radius * radius;
        int x0 = ((int) Math.floor(from.x - radius)) >> 4, x1 = ((int) Math.floor(from.x + radius)) >> 4;
        int z0 = ((int) Math.floor(from.z - radius)) >> 4, z1 = ((int) Math.floor(from.z + radius)) >> 4;
        for (int cx = x0; cx <= x1; cx++) for (int cz = z0; cz <= z1; cz++) {
            var set = chunks.get(ChunkPos.asLong(cx, cz));
            if (set == null) continue;
            for (var it = set.iterator(); it.hasNext(); ) {
                long packed = it.nextLong();
                BlockPos pos = BlockPos.of(packed);
                if (from.distanceToSqr(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) > r2) continue;
                if (!world.hasChunkAt(pos) || !kept(world.getBlockEntity(pos))) { (stale == null ? stale = new ArrayList<>() : stale).add(packed); continue; }
                out.add(pos);
            }
        }
        if (stale != null) for (long packed : stale) remove(world.dimension(), packed);
        return out;
    }

}
