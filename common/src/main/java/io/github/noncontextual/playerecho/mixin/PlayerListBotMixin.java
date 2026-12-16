package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.BotJoinLines;
import io.github.noncontextual.playerecho.bot.BotListener;
import io.github.noncontextual.playerecho.bot.BotPlayer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** p2 §3.1：兵上线用 BotListener，重生（末地出口）仍是 BotPlayer */
@Mixin(PlayerList.class)
public abstract class PlayerListBotMixin {
    @WrapOperation(method = "placeNewPlayer", at = @At(value = "NEW",
            target = "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/server/network/CommonListenerCookie;)Lnet/minecraft/server/network/ServerGamePacketListenerImpl;"))
    private ServerGamePacketListenerImpl fakesoldiers$botListener(MinecraftServer server, Connection connection, ServerPlayer player, CommonListenerCookie cookie,
                                                                  Operation<ServerGamePacketListenerImpl> original) {
        return player instanceof BotPlayer ? new BotListener(server, connection, player, cookie) : original.call(server, connection, player, cookie);
    }

    // QUIETJOIN1213
    @WrapOperation(method = "placeNewPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private void fakesoldiers$botJoinLine(PlayerList list, Component line, boolean overlay, Operation<Void> original, @Local(argsOnly = true) ServerPlayer player) {
        if (!BotJoinLines.joined(player)) original.call(list, line, overlay);
    }

    @WrapOperation(method = "respawn", at = @At(value = "NEW",
            target = "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerLevel;Lcom/mojang/authlib/GameProfile;Lnet/minecraft/server/level/ClientInformation;)Lnet/minecraft/server/level/ServerPlayer;"))
    private ServerPlayer fakesoldiers$botRespawn(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation info,
                                                 Operation<ServerPlayer> original, @Local(argsOnly = true) ServerPlayer old) {
        return old instanceof BotPlayer bot ? bot.respawn(server, level, profile, info) : original.call(server, level, profile, info);
    }
}
