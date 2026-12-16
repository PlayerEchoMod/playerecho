package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.WitherCannonHooks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** 凋灵炮（design/wither_cannon.md §3）：头颅命中时的原版爆炸照常发生；炮弹记落点，「不破坏方块」的来源类型 MOB → NONE（原版 NONE = DestructionType.KEEP） */
@Mixin(WitherSkull.class)
public abstract class WitherSkullEntityMixin {
    @WrapOperation(method = "onHit", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;explode(Lnet/minecraft/world/entity/Entity;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;)V"))
    private void playerecho$cannonImpact(Level world, Entity source, double x, double y, double z, float power, boolean fire, Level.ExplosionInteraction type,
                                         Operation<Void> original) {
        WitherSkull skull = (WitherSkull) (Object) this;
        Level.ExplosionInteraction t = WitherCannonHooks.impact(skull, type);
        ExplosionRules.begin(WitherCannonHooks.isWarhead(skull));
        try {
            original.call(world, source, x, y, z, power, fire, t);
        } finally {
            ExplosionRules.end();
        }
    }
}
