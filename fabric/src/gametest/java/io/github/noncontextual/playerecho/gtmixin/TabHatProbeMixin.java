package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.JamatoBossGameTests;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
public abstract class TabHatProbeMixin {
    @Inject(method = "broadcastAll(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void playerecho$observeTab(Packet<?> packet, CallbackInfo ci) {
        JamatoBossGameTests.observeTab(packet);
    }
}
