package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SoldierHost.class, remap = false)
abstract class UseInputMixin {
    @Inject(method = "write", at = @At("HEAD"))
    private void use(List<Intent> granted, CallbackInfo ci) {
        GtInput.use(granted);
    }
}
