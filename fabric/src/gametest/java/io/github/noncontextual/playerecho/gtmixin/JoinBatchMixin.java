package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.army.GtArmies;
import io.github.noncontextual.playerecho.army.NullArmy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = NullArmy.class, remap = false)
abstract class JoinBatchMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private static void begin(CallbackInfo ci) {
        GtArmies.waiting = null;
    }
}
