package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.MaceItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * MaceItem's vanilla splash knockback bypasses LivingEntity.takeKnockback. The lambda inside knockback keeps its intermediary name under Loom
 * and its Mojang name on NeoForge, so both names are listed unmapped (neoforge_port_p3_multiloader §4.1); the call target is remapped as usual.
 */
@Mixin(MaceItem.class)
public abstract class MaceItemMixin {
    @WrapOperation(method={"method_58409","lambda$knockback$0"}, remap=false, at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;push(DDD)V", remap=true))
    private static void fakesoldiers$auditSmash(LivingEntity entity, double x, double y, double z, Operation<Void> original) {
        Hooks.observation.impulse(entity, Math.hypot(x,z));
        original.call(entity,x,y,z);
    }
}
