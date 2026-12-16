package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.3：每名玩家每 tick 的区块批发送（tickWorlds 末尾），与其中真的构建了几个区块数据包（兵 / 真人分开） */
@Mixin(PlayerChunkSender.class)
public abstract class TpChunkSenderMixin {
    @Inject(method = "sendNextChunks", at = @At("HEAD"))
    private void playerecho$begin(ServerPlayer player, CallbackInfo ci) {
        if (TickProf.on) TickProf.beginSend(player);
    }

    @Inject(method = "sendNextChunks", at = @At("RETURN"))
    private void playerecho$end(ServerPlayer player, CallbackInfo ci) {
        if (TickProf.on) TickProf.endSend();
    }

    @Inject(method = "sendChunk", at = @At("HEAD"))
    private static void playerecho$packet(ServerGamePacketListenerImpl handler, ServerLevel world, LevelChunk chunk, CallbackInfo ci) {
        if (TickProf.on) TickProf.chunkPacket();
    }
}
