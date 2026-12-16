package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.3：实体追踪（tickEntityMovement；逐追踪器的 EntityTrackerEntry.tick 在 TpTrackerEntryMixin）、每名玩家的视野区块检查、玩家位置更新 */
@Mixin(ChunkMap.class)
public abstract class TpChunkLoadingMixin {
    @Unique
    private int playerecho$posCol = -1;

    @Inject(method = "tick()V", at = @At("HEAD"))
    private void playerecho$trackBegin(CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.TRACKING);
    }

    @Inject(method = "tick()V", at = @At("RETURN"))
    private void playerecho$trackEnd(CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.TRACKING);
    }

    @Inject(method = "updateChunkTracking(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"))
    private void playerecho$watchBegin(ServerPlayer player, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.WATCH);
    }

    @Inject(method = "updateChunkTracking(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("RETURN"))
    private void playerecho$watchEnd(ServerPlayer player, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.WATCH);
    }

    @Inject(method = "move", at = @At("HEAD"))
    private void playerecho$posBegin(ServerPlayer player, CallbackInfo ci) {
        if (!TickProf.on) return;
        playerecho$posCol = TickProf.playerCol(player, TickProf.POS_S, TickProf.POS_R);
        if (playerecho$posCol >= 0) TickProf.begin(playerecho$posCol);
    }

    @Inject(method = "move", at = @At("RETURN"))
    private void playerecho$posEnd(ServerPlayer player, CallbackInfo ci) {
        if (TickProf.on && playerecho$posCol >= 0) TickProf.end(playerecho$posCol);
        playerecho$posCol = -1;
    }
}
