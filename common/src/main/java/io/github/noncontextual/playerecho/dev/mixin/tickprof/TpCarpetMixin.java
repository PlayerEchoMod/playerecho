package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.5：Carpet 的假人动作包（每名玩家每 tick 一次）；没装 Carpet 时这个 mixin 不生效 */
@Pseudo
@Mixin(targets = "carpet.helpers.EntityPlayerActionPack", remap = false)
public abstract class TpCarpetMixin {
    @Inject(method = "onUpdate", at = @At("HEAD"), remap = false)
    private void playerecho$begin(CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.CARPET_ACTION);
    }

    @Inject(method = "onUpdate", at = @At("RETURN"), remap = false)
    private void playerecho$end(CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.CARPET_ACTION);
    }
}
