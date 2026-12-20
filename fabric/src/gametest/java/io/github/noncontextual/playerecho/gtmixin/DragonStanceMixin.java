package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.brain.skill.style.FightPort;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "io.github.noncontextual.playerecho.unit.MeleeKeys", remap = false)
abstract class DragonStanceMixin {
    @Inject(method = "dragonFront", at = @At("HEAD"), cancellable = true)
    private void stance(ServerPlayer player, LivingEntity target, float cd, boolean mace, CallbackInfoReturnable<FightPort.Step> ci) {
        if (!GtInput.dragonStance) ci.setReturnValue(null);
    }
}
