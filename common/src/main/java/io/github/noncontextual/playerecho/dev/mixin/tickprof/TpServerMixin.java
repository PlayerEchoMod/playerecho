package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/** 整 tick 画像（docs/design/tick_profile.md §2.1）：主循环一圈、收包、tick、世界、网络、tick 之间的等待与任务 */
@Mixin(MinecraftServer.class)
public abstract class TpServerMixin {
    @Inject(method = "processPacketsAndTick", at = @At("HEAD"))
    private void playerecho$loopHead(boolean sprinting, CallbackInfo ci) {
        if (TickProf.ENABLED) TickProf.loopHead((MinecraftServer) (Object) this);
    }

    @Inject(method = "processPacketsAndTick", at = @At("RETURN"))
    private void playerecho$loopReturn(boolean sprinting, CallbackInfo ci) {
        if (TickProf.on) TickProf.loopReturn();
    }

    @Inject(method = "processPacketsAndTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/PacketProcessor;processQueuedPackets()V"))
    private void playerecho$packetsBegin(boolean sprinting, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.PACKETS);
    }

    @Inject(method = "processPacketsAndTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/PacketProcessor;processQueuedPackets()V", shift = At.Shift.AFTER))
    private void playerecho$packetsEnd(boolean sprinting, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.PACKETS);
    }

    /** 单人暂停时 processPacketsAndTick 照转但 IntegratedServer.tick 不调 super.tick：这一圈不算一个 tick */
    @Inject(method = "tickServer", at = @At("HEAD"))
    private void playerecho$ticked(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.ticked();
    }

    /** tick 在调用处计：包住所有 mod 注在 tick 头尾的东西（Fabric 的 END_SERVER_TICK 在 tick 的 TAIL）与单人的 IntegratedServer.tick 外壳 */
    @Inject(method = "processPacketsAndTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;tickServer(Ljava/util/function/BooleanSupplier;)V"))
    private void playerecho$tickBegin(boolean sprinting, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.TICK);
    }

    @Inject(method = "processPacketsAndTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;tickServer(Ljava/util/function/BooleanSupplier;)V", shift = At.Shift.AFTER))
    private void playerecho$tickEnd(boolean sprinting, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.TICK);
    }

    @Inject(method = "tickChildren", at = @At("HEAD"))
    private void playerecho$worldsBegin(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.WORLDS);
    }

    @Inject(method = "tickChildren", at = @At("RETURN"))
    private void playerecho$worldsEnd(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.WORLDS);
    }

    @Inject(method = "tickConnection", at = @At("HEAD"))
    private void playerecho$netBegin(CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.NETIO);
    }

    @Inject(method = "tickConnection", at = @At("RETURN"))
    private void playerecho$netEnd(CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.NETIO);
    }

    @Inject(method = "waitForTasks", at = @At("HEAD"))
    private void playerecho$waitBegin(CallbackInfo ci) {
        if (TickProf.on) TickProf.beginBetween(TickProf.WAIT);
    }

    @Inject(method = "waitForTasks", at = @At("RETURN"))
    private void playerecho$waitEnd(CallbackInfo ci) {
        if (TickProf.on) TickProf.endBetween(TickProf.WAIT);
    }

    @Inject(method = "doRunTask(Lnet/minecraft/server/TickTask;)V", at = @At("HEAD"))
    private void playerecho$taskBegin(CallbackInfo ci) {
        if (TickProf.on) TickProf.beginBetween(TickProf.TASKS);
    }

    @Inject(method = "doRunTask(Lnet/minecraft/server/TickTask;)V", at = @At("RETURN"))
    private void playerecho$taskEnd(CallbackInfo ci) {
        if (TickProf.on) TickProf.endBetween(TickProf.TASKS);
    }
}
