package io.github.noncontextual.playerecho.mixin.client;

import io.github.noncontextual.playerecho.platform.client.MistView;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(FogRenderer.class)
public abstract class EntryFogMixin {
    @ModifyVariable(method = "setupFog", at = @At("STORE"), index = 8)
    private float playerecho$mist(float blocks, Camera camera, int chunks, DeltaTracker delta, float sky, ClientLevel world) {
        return MistView.distance(world, blocks);
    }
}
