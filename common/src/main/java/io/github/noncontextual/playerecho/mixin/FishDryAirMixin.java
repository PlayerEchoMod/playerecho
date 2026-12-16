package io.github.noncontextual.playerecho.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.fish.WaterAnimal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WaterAnimal.class)
public abstract class FishDryAirMixin {
    @Inject(method = "handleAirSupply", at = @At("HEAD"), cancellable = true)
    private void playerecho$keepAir(ServerLevel world, int previousAir, CallbackInfo ci) {
        if ((Object) this instanceof AbstractFish fish && fish.getTags().contains("playerecho_dry_fish")) {
            if (!fish.isInvulnerable()) fish.setInvulnerable(true);
            fish.setAirSupply(fish.getMaxAirSupply());
            ci.cancel();
        }
    }
}
