package io.github.noncontextual.playerecho.brain.mt;

import io.github.noncontextual.playerecho.mixin.ServerChunkManagerInvoker;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import io.github.noncontextual.playerecho.brain.core.MtGuard;

/**
 * 预先解析好的区块视图（perf_mt.md §3.4，D4）：每个世界一张 区块号 → WorldChunk 表，原版 BlockView 的「工作线程语义」实现——只读表，
 * 查不到就 {@link MtAbort}，绝不调 chunk manager。表只在主线程填：读 ChunkHolder 的 FULL 区块（= ServerChunkManager.getWorldChunk 的结果，
 * 但不写它的 4 格缓存、不加票，所以填表不改原版状态），没加载的不记。CHUNK_UNLOAD 时删（PlayerEcho 注册）。
 * <p>
 * 主线程上的世界读数不走这里：{@link MtWorld} 在主线程照旧调原版（结果与今天逐次相同）；这张表给工作线程（MT-2 起）和 verify 的比对用。
 */
public final class ChunkView implements BlockGetter {
    private static final Map<Level, ChunkView> VIEWS = new IdentityHashMap<>();
    final Level world;
    final ChunkTable<LevelChunk> table;

    ChunkView(Level world, ChunkTable<LevelChunk> table) {
        this.world = world;
        this.table = table;
    }

    /** 这个世界的视图；第一次在主线程建 */
    public static ChunkView of(Level w) {
        ChunkView v = VIEWS.get(w);
        if (v != null) return v;
        MtGuard.check("ChunkView.of(new world)");
        v = new ChunkView(w, new ChunkTable<>(key -> loaded(w, key)));
        VIEWS.put(w, v);
        return v;
    }

    /** 已加载到 FULL 的区块，否则 null；只读 holder，不动原版缓存与票 */
    static LevelChunk loaded(Level w, long key) {
        if (!(w instanceof ServerLevel sw)) return null;
        ChunkHolder h = ((ServerChunkManagerInvoker) sw.getChunkSource()).fakesoldiers$holder(key);
        return h != null && h.getChunkIfPresent(ChunkStatus.FULL) instanceof LevelChunk c ? c : null;
    }

    public static void unloaded(Level w, int cx, int cz) {
        ChunkView v = VIEWS.get(w);
        if (v != null) v.table.unload(ChunkPos.asLong(cx, cz));
    }

    public static void clear() {
        VIEWS.clear();
    }

    /** 主线程：以 (bx, bz) 所在区块为中心 (2r+1)² 个区块解析进表（已在表里的不再问） */
    public void prefetchAround(int bx, int bz, int r) {
        int cx = bx >> 4, cz = bz >> 4;
        for (int x = cx - r; x <= cx + r; x++)
            for (int z = cz - r; z <= cz + r; z++) table.prefetch(ChunkPos.asLong(x, z));
    }

    public LevelChunk prefetch(int cx, int cz) {
        return table.prefetch(ChunkPos.asLong(cx, cz));
    }

    public void prefetchBox(int minX, int minZ, int maxX, int maxZ) {
        for (int x = minX >> 4; x <= maxX >> 4; x++)
            for (int z = minZ >> 4; z <= maxZ >> 4; z++) prefetch(x, z);
    }

    public boolean emptyCollision(BlockPos pos) {
        var state = getBlockState(pos);
        if (state.getBlock().hasDynamicShape()) throw new MtAbort("dynamic collision shape");
        return state.getCollisionShape(this, pos).isEmpty();
    }

    /** verify：表里的区块对象还是不是现在加载着的那一个；不是就记一次并换成现在的 */
    public void audit(int cx, int cz) {
        long key = ChunkPos.asLong(cx, cz);
        LevelChunk had = table.peek(key);
        if (had == null) return;
        LevelChunk now = loaded(world, key);
        if (now == had) return;
        Mt.stale(world.dimension().identifier() + " " + cx + "," + cz);
        table.replace(key, now);
    }

    /** 连续读同一区块的很多格时先取一次；没有就中止 */
    public LevelChunk chunkAt(int x, int z) {
        return table.get(ChunkPos.asLong(x, z));
    }

    private LevelChunk chunk(BlockPos pos) {
        return table.get(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
    }

    /** = World.getBlockState（isInLoadLimit 外 VOID_AIR；javap 1.21.11） */
    @Override
    public BlockState getBlockState(BlockPos pos) {
        if (!world.isInValidBounds(pos)) return Blocks.VOID_AIR.defaultBlockState();
        return chunk(pos).getBlockState(pos);
    }

    /** = World.getFluidState */
    @Override
    public FluidState getFluidState(BlockPos pos) {
        if (!world.isInValidBounds(pos)) return Fluids.EMPTY.defaultFluidState();
        return chunk(pos).getFluidState(pos);
    }

    /**
     * = World.getBlockEntity 在主线程的结果（WorldChunk.getBlockEntity(pos, IMMEDIATE)），但只读表：原版查不到时会读待加载的 NBT 或现建，
     * 已移除的会从表里删——这几种情况都中止
     */
    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        if (!world.isInValidBounds(pos)) return null;
        LevelChunk c = chunk(pos);
        BlockEntity be = c.getBlockEntities().get(pos);
        if (be != null) {
            if (be.isRemoved()) throw new MtAbort("blockEntity");
            return be;
        }
        if (c.getBlockEntityNbt(pos) != null || c.getBlockState(pos).hasBlockEntity()) throw new MtAbort("blockEntity");
        return null;
    }

    @Override
    public int getHeight() {
        return world.getHeight();
    }

    @Override
    public int getMinY() {
        return world.getMinY();
    }

    public net.minecraft.world.level.CollisionGetter ordinaryCollision() {
        return new OrdinaryCollision(this);
    }

    private record OrdinaryCollision(ChunkView chunks) implements net.minecraft.world.level.CollisionGetter {
        @Override public BlockGetter getChunkForCollisions(int x, int z) { return this; }
        @Override public int getHeight() { return chunks.getHeight(); }
        @Override public int getMinY() { return chunks.getMinY(); }
        @Override public net.minecraft.world.level.border.WorldBorder getWorldBorder() { return chunks.world.getWorldBorder(); }
        @Override public java.util.List<net.minecraft.world.phys.shapes.VoxelShape> getEntityCollisions(
                net.minecraft.world.entity.Entity entity, net.minecraft.world.phys.AABB box) {
            throw new MtAbort("entity collision");
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            BlockState state = chunks.getBlockState(pos);
            var block = state.getBlock();
            // SnowyDirtBlock and its grass/mycelium subclasses inherit BlockBehaviour.getCollisionShape.
            if (block.getClass() != net.minecraft.world.level.block.AirBlock.class
                    && block.getClass() != net.minecraft.world.level.block.Block.class
                    && block != Blocks.GRASS_BLOCK && block != Blocks.PODZOL && block != Blocks.MYCELIUM
                    && block != Blocks.BARRIER) {
                if (io.github.noncontextual.playerecho.brain.core.Prof.profile)
                    io.github.noncontextual.playerecho.brain.core.Prof.count("collision:unsupported:"
                            + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block), 1);
                throw new MtAbort("collision shape");
            }
            return state;
        }

        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { throw new MtAbort("block entity"); }
    }
}
