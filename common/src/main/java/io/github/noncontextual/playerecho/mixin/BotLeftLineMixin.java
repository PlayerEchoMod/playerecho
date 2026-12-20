package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.BotJoinLines;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** QUIETJOIN1213：Bot 退出的那一行；解散跟进服同一个开关，阵亡另一个（BotJoinLines.quietLeft） */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class BotLeftLineMixin {
    @Shadow public ServerPlayer player;

    @WrapOperation(method = "removePlayerFromWorld", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private void fakesoldiers$botLeftLine(PlayerList list, Component line, boolean overlay, Operation<Void> original) {
        if (!BotJoinLines.quietLeft(player)) original.call(list, line, overlay);
    }
}
