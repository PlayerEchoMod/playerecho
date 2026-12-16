package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.brain.skill.style.FightPort;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BotUnit.class, remap = false)
abstract class UnitObservationMixin {
    @Inject(method = "loadedHop", at = @At("TAIL"))
    private void hop(ServerPlayer player, Vec3 dir, boolean standOff, int toFire, CallbackInfo ci) {
        var counts = GtInput.hits((BotUnit) (Object) this);
        counts.loadedHops++;
        if (standOff) counts.loadedStandHops++;
    }

    @Inject(method = "dragonFront", at = @At("HEAD"), cancellable = true)
    private void stance(ServerPlayer player, LivingEntity target, float cd, boolean mace, CallbackInfoReturnable<FightPort.Step> ci) {
        if (!GtInput.dragonStance) ci.setReturnValue(null);
    }
}
