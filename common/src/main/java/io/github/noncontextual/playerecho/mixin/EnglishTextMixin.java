package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 发给玩家的包先过 {@link Hooks#outgoing}（不用中文的玩家看到英文） */
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class EnglishTextMixin {
    @ModifyVariable(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;)V", at = @At("HEAD"), argsOnly = true)
    private Packet<?> playerecho$english(Packet<?> packet) {
        return (Object) this instanceof ServerGamePacketListenerImpl game ? Hooks.outgoing.apply(game.player, packet) : packet;
    }
}
