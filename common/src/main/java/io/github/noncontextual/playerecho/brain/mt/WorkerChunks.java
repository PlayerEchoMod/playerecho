package io.github.noncontextual.playerecho.brain.mt;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.EmptyLevelChunk;

/**
 * FREEZE1212b：工作线程漏到原版取区块时的答复（MtChunkFallbackMixin）。读的是已发布的 FULL 区块（同 ChunkView，屏障里主线程不动区块表），
 * 没加载：load = false 给 null（同原版），否则给空区块 = 虚空（同 FREEZE1212 的 MtWorld 口径）。每次都是漏网的调用点，前 5 次带栈记下来以便挪回主线程
 */
public final class WorkerChunks {
    private static final AtomicLong LEAKS = new AtomicLong();

    public static void clearRuntime() {
        LEAKS.set(0);
    }

    private WorkerChunks() {}

    public static ChunkAccess fallback(ServerLevel w, int x, int z, boolean load) {
        long n = LEAKS.incrementAndGet();
        if (n <= 5) ModLog.LOG.warn("[mt] brain worker asked for chunk {},{} ({}); served without main-thread join", x, z, Thread.currentThread().getName(), new Throwable("call site"));
        else if (n % 10000 == 0) ModLog.LOG.warn("[mt] brain worker chunk reads served off-thread: {}", n);
        var chunk = ChunkView.loaded(w, ChunkPos.asLong(x, z));
        if (chunk != null || !load) return chunk;
        return new EmptyLevelChunk(w, new ChunkPos(x, z), w.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS));
    }
}
