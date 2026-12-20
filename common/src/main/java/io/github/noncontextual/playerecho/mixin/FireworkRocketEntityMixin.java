package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Records vanilla rocket acceleration between player ticks, including the armor-swap tick. */
@Mixin(FireworkRocketEntity.class)
public abstract class FireworkRocketEntityMixin {
    @WrapOperation(method="tick", at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void fakesoldiers$auditRocket(LivingEntity entity, Vec3 velocity, Operation<Void> original) {
        Hooks.observation.impulse(entity, velocity.subtract(entity.getDeltaMovement()).horizontalDistance());
        if (entity instanceof net.minecraft.server.level.ServerPlayer p) io.github.noncontextual.playerecho.input.InputTick.rocketed(p);
        original.call(entity, velocity);
    }
}
