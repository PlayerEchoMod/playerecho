package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtScope;
import io.github.noncontextual.playerecho.unit.CombatScope;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = CombatScope.class, remap = false)
abstract class ScopeMixin implements GtScope {
    @Unique private double playerecho$blocks = Double.NaN;

    @Override public void playerecho$radius(double blocks) {
        playerecho$blocks = blocks;
    }

    @Inject(method = "scopeRadius", at = @At("HEAD"), cancellable = true)
    private void pin(int chunks, CallbackInfoReturnable<Double> result) {
        if (!Double.isNaN(playerecho$blocks)) result.setReturnValue(playerecho$blocks);
    }
}
