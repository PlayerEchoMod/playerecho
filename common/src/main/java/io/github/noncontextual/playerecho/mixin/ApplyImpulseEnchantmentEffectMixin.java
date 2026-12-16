package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;

import io.github.noncontextual.playerecho.input.BotInput;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.enchantment.effects.ApplyEntityImpulse;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lunge 等原版附魔冲量不走 takeKnockback，按实际增加的速度记外力预算。 */
@Mixin(ApplyEntityImpulse.class)
public abstract class ApplyImpulseEnchantmentEffectMixin {
    @WrapOperation(method = "apply",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;addDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void fakesoldiers$auditImpulse(Entity e, Vec3 v, Operation<Void> original) {
        Hooks.observation.impulse(e, v.horizontalDistance());
        original.call(e, v);
        BotInput.vanillaLunge(e, v.horizontalDistance());
    }
}
