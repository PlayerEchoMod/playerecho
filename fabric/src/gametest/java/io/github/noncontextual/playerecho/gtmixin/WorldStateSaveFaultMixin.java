package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.StealthSaveFault;
import io.github.noncontextual.playerecho.world.WorldState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = WorldState.class, remap = false)
public abstract class WorldStateSaveFaultMixin {
    @Inject(method = "save", at = @At("HEAD"), cancellable = true, remap = false)
    private static void playerecho$rejectWrite(CallbackInfoReturnable<Boolean> ci) {
        if (StealthSaveFault.reject() || io.github.noncontextual.playerecho.GlideSaveFault.reject()) ci.setReturnValue(false);
    }
}
