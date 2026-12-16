package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = UnitSpec.class, remap = false)
abstract class PinnedTiersMixin {
    @Inject(method = "override", at = @At("HEAD"), cancellable = true)
    private static void keepDrawnTier(ResolvedProfile profile, String key, Object value, CallbackInfo ci) {
        if (UnitDraw.bestBotForTests && key.startsWith("tier.")) ci.cancel();
    }
}
