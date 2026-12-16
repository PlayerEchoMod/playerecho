package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 守卫（perf_mt.md §3.5）：大脑工作线程上取区块直接抛异常。原版在别的线程上 getChunk 排到主线程执行器再 join（主线程在等工作线程 = 死锁），
 * getWorldChunk 直接返回 null（被当成没加载，结果悄悄变了；javap 1.21.11）。
 * 用 ModifyVariable 原样返回 x，而不是 @Inject：每次 World.getBlockState 都经过 getChunk，@Inject 每次要建一个 CallbackInfo。
 * docs/design/perf_parallel_decide.md ADR M1
 */
@Mixin(ServerChunkCache.class)
public abstract class MtChunkGuardMixin {
    @ModifyVariable(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", at = @At("HEAD"),
            argsOnly = true, ordinal = 0)
    private int fakesoldiers$guardGetChunk(int x, @Local(argsOnly = true, ordinal = 1) int z) {
        MtGuard.check("ServerChunkManager.getChunk", x, z);
        return x;
    }

    @ModifyVariable(method = "getChunkNow(II)Lnet/minecraft/world/level/chunk/LevelChunk;", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int fakesoldiers$guardGetWorldChunk(int x, @Local(argsOnly = true, ordinal = 1) int z) {
        MtGuard.check("ServerChunkManager.getWorldChunk", x, z);
        return x;
    }

    @ModifyVariable(method = "getChunkFuture", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int fakesoldiers$guardGetChunkFuture(int x, @Local(argsOnly = true, ordinal = 1) int z) {
        MtGuard.check("ServerChunkCache.getChunkFuture", x, z);
        return x;
    }

    @Inject(method = "addTicket", at = @At("HEAD"))
    private void fakesoldiers$guardAddTicket(CallbackInfo ci) {
        MtGuard.check("ServerChunkCache.addTicket");
    }
}
