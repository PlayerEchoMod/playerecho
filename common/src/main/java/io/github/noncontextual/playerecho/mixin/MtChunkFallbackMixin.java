package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.mt.WorkerChunks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * FREEZE1212b：大脑工作线程上取区块不排回主线程。原版（lithium 重写后在它的 getChunkOffThread 里）把请求 supplyAsync 到主线程执行器再 join，
 * 主线程这时在 DecisionPool 屏障里等工作线程 → 互等，整服卡死（没装 C2ME 的服；群友 12-12 线程转储、本地去掉 C2ME 复现 3/3）。
 * 只包 supplyAsync 这一处（只有非主线程会走到，主线程热路径不经过）：工作线程上直接给已加载的 FULL 区块，没加载按虚空（WorkerChunks）。
 * priority 1500：排在 lithium 之后，才能注入它合并进来的 getChunkOffThread；两处都 require = 0，哪处不存在就跳过
 */
@Mixin(value = ServerChunkCache.class, priority = 1500)
public abstract class MtChunkFallbackMixin {
    @Shadow @Final ServerLevel level;

    @WrapOperation(method = {"getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", "getChunkOffThread"},
            at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"),
            require = 0)
    private CompletableFuture<?> fakesoldiers$noJoinOnWorker(Supplier<?> task, Executor executor, Operation<CompletableFuture<?>> original,
                                                          @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z,
                                                          @Local(argsOnly = true) boolean load) {
        if (!MtGuard.onWorker()) return original.call(task, executor);
        return CompletableFuture.completedFuture(WorkerChunks.fallback(level, x, z, load));
    }
}
