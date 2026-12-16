package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.TerrainFixture;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "io.github.noncontextual.playerecho.army.LeaderArmy", remap = false)
public abstract class TerrainFixtureMixin {
    @Inject(method = {"terrainAllowed(Lnet/minecraft/server/level/ServerPlayer;)Z", "digAllowed(Lnet/minecraft/server/level/ServerPlayer;)Z", "placeAllowed(Lnet/minecraft/server/level/ServerPlayer;)Z"}, at = @At("HEAD"), cancellable = true, remap = false)
    private static void playerecho$fixtureTerrain(ServerPlayer player, CallbackInfoReturnable<Boolean> ci) {
        if (!TerrainFixture.enabled) ci.setReturnValue(false);
    }
}
