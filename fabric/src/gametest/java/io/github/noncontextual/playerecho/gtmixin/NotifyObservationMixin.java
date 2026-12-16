package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtEvents;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LeaderNotify.class, remap = false)
abstract class NotifyObservationMixin {
    @Inject(method = "actionBar(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/Component;)V", at = @At("HEAD"))
    private static void observe(ServerPlayer player, Component message, CallbackInfo ci) {
        if (GtEvents.notifyLogging && player != null && message != null && !message.getString().isEmpty())
            GtEvents.notifications.add(player.getName().getString() + ": " + message.getString());
    }
}
