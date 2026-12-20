package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.unit.BotUnit;
import java.util.List;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Soldier.class, remap = false)
abstract class SoldierInputMixin {
    @Shadow @Final private BotUnit u;

    @Inject(method = "write", at = @At(value = "INVOKE", target = "Lio/github/noncontextual/playerecho/unit/Soldier;observesMace()Z"))
    private void grants(List<Intent> granted, CallbackInfo ci) {
        GtInput.granted(u, granted);
    }
}
