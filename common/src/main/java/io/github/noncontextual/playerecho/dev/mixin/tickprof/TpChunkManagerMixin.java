package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.util.profiling.ProfilerFiller;

/** 整 tick 画像 §2.2：区块管理的 tick——票、区块持有者更新、区块刻（刷怪准备 / 随机刻 / 刷怪器）、方块变化广播、卸载与存盘；tick 之间的区块主线程任务 */
@Mixin(ServerChunkCache.class)
public abstract class TpChunkManagerMixin {
    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At("HEAD"))
    private void playerecho$begin(BooleanSupplier keepTicking, boolean tickChunks, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.CHUNKMGR);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At("RETURN"))
    private void playerecho$end(BooleanSupplier keepTicking, boolean tickChunks, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.CHUNKMGR);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/TicketStorage;purgeStaleTickets(Lnet/minecraft/server/level/ChunkMap;)V"))
    private void playerecho$ticketsBegin(BooleanSupplier keepTicking, boolean tickChunks, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.TICKETS);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/TicketStorage;purgeStaleTickets(Lnet/minecraft/server/level/ChunkMap;)V", shift = At.Shift.AFTER))
    private void playerecho$ticketsEnd(BooleanSupplier keepTicking, boolean tickChunks, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.TICKETS);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ChunkMap;tick(Ljava/util/function/BooleanSupplier;)V"))
    private void playerecho$unloadBegin(BooleanSupplier keepTicking, boolean tickChunks, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.CHUNKUNLOAD);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ChunkMap;tick(Ljava/util/function/BooleanSupplier;)V", shift = At.Shift.AFTER))
    private void playerecho$unloadEnd(BooleanSupplier keepTicking, boolean tickChunks, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.CHUNKUNLOAD);
    }

    // 区块持有者更新只计 tick 里这一次（getChunk 等别处也会调 updateChunks，那些归各自调用方）
    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;runDistanceManagerUpdates()Z"))
    private void playerecho$holdersBegin(BooleanSupplier keepTicking, boolean tickChunks, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.HOLDERS);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;runDistanceManagerUpdates()Z", shift = At.Shift.AFTER))
    private void playerecho$holdersEnd(BooleanSupplier keepTicking, boolean tickChunks, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.HOLDERS);
    }

    @Inject(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V", at = @At("HEAD"))
    private void playerecho$chunksBegin(ProfilerFiller profiler, long time, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.TICKCHUNKS);
    }

    @Inject(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V", at = @At("RETURN"))
    private void playerecho$chunksEnd(ProfilerFiller profiler, long time, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.TICKCHUNKS);
    }

    @Inject(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/NaturalSpawner;createState(ILjava/lang/Iterable;Lnet/minecraft/world/level/NaturalSpawner$ChunkGetter;Lnet/minecraft/world/level/LocalMobCapCalculator;)Lnet/minecraft/world/level/NaturalSpawner$SpawnState;"))
    private void playerecho$setupBegin(ProfilerFiller profiler, long time, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.SPAWNSETUP);
    }

    @Inject(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/NaturalSpawner;createState(ILjava/lang/Iterable;Lnet/minecraft/world/level/NaturalSpawner$ChunkGetter;Lnet/minecraft/world/level/LocalMobCapCalculator;)Lnet/minecraft/world/level/NaturalSpawner$SpawnState;", shift = At.Shift.AFTER))
    private void playerecho$setupEnd(ProfilerFiller profiler, long time, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.SPAWNSETUP);
    }

    @Inject(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap;forEachBlockTickingChunk(Ljava/util/function/Consumer;)V"))
    private void playerecho$randomBegin(ProfilerFiller profiler, long time, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.RANDOMTICK);
    }

    @Inject(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap;forEachBlockTickingChunk(Ljava/util/function/Consumer;)V", shift = At.Shift.AFTER))
    private void playerecho$randomEnd(ProfilerFiller profiler, long time, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.RANDOMTICK);
    }

    @Inject(method = "broadcastChangedChunks", at = @At("HEAD"))
    private void playerecho$broadcastBegin(ProfilerFiller profiler, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.BROADCAST);
    }

    @Inject(method = "broadcastChangedChunks", at = @At("RETURN"))
    private void playerecho$broadcastEnd(ProfilerFiller profiler, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.BROADCAST);
    }

    @Inject(method = "pollTask", at = @At("HEAD"))
    private void playerecho$tasksBegin(CallbackInfoReturnable<Boolean> cir) {
        if (TickProf.on) TickProf.beginBetween(TickProf.CHUNKTASKS);
    }

    @Inject(method = "pollTask", at = @At("RETURN"))
    private void playerecho$tasksEnd(CallbackInfoReturnable<Boolean> cir) {
        if (TickProf.on) TickProf.endBetween(TickProf.CHUNKTASKS);
    }
}
