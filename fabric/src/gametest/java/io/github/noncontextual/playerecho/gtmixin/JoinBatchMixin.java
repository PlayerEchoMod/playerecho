package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.army.GtArmies;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Iterator;
import java.util.Map;

@Mixin(value = NullArmy.class, remap = false)
abstract class JoinBatchMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private static void begin(CallbackInfo ci) {
        GtArmies.waiting = null;
    }

    @Inject(method = "enlistOnline", at = @At("HEAD"), cancellable = true)
    private static void waitForBatch(MinecraftServer server, ServerPlayer player, Map.Entry<?, ?> entry, Iterator<?> it, CallbackInfo ci) {
        if (GtArmies.waitForBatch(server)) ci.cancel();
    }
}
