package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.2 / H1：兵自己的推挤（tickCramming：取重叠实体 + 逐个 pushAwayFrom）与装备变化同步 */
@Mixin(LivingEntity.class)
public abstract class TpLivingMixin {
    @Inject(method = "pushEntities", at = @At("HEAD"))
    private void playerecho$cramBegin(CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.begin(TickProf.S_CRAM);
    }

    @Inject(method = "pushEntities", at = @At("RETURN"))
    private void playerecho$cramEnd(CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.end(TickProf.S_CRAM);
    }

    @Inject(method = "detectEquipmentUpdates()V", at = @At("HEAD"))
    private void playerecho$equipBegin(CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.begin(TickProf.S_EQUIP);
    }

    @Inject(method = "detectEquipmentUpdates()V", at = @At("RETURN"))
    private void playerecho$equipEnd(CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.end(TickProf.S_EQUIP);
    }
}
