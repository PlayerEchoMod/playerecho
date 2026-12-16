package io.github.noncontextual.playerecho.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** ChunkView 填表（perf_mt.md §3.4）：ServerChunkManager.getChunkHolder(long) 只读 holder 表，不像 getWorldChunk 那样写 4 格缓存 */
@Mixin(ServerChunkCache.class)
public interface ServerChunkManagerInvoker {
    @Invoker("getVisibleChunkIfPresent")
    ChunkHolder fakesoldiers$holder(long pos);
}
