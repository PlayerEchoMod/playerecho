package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.army.GtArmies;
import io.github.noncontextual.playerecho.army.BotSpawning;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Iterator;
import java.util.Map;

@Mixin(value = BotSpawning.class, remap = false)
abstract class JoinWaitMixin {
    @Inject(method = "enlistOnline", at = @At("HEAD"), cancellable = true)
    private static void waitForBatch(MinecraftServer server, ServerPlayer player, Map.Entry<?, ?> entry, Iterator<?> it, CallbackInfo ci) {
        if (GtArmies.waitForBatch(server)) ci.cancel();
    }
}
