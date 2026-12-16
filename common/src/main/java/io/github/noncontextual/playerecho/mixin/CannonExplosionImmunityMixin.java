package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.weapons.WitherCannonHooks;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 凋灵炮（design/wither_cannon.md §3）：飞行中的炮弹不吃别的炮弹的爆炸击退。原版 ExplosionImpl.damageEntities 对不免疫的实体 addVelocity，
 * 而头颅每 tick 沿当前速度方向加速（applyDrag），被推歪的弹头会以恒速一直平飞（验收 ac_cannon_multiround 落点 157 格）
 */
@Mixin(Entity.class)
public abstract class CannonExplosionImmunityMixin {
    @Inject(method = "ignoreExplosion", at = @At("HEAD"), cancellable = true)
    private void playerecho$cannonImmune(Explosion explosion, CallbackInfoReturnable<Boolean> cir) {
        if (WitherCannonHooks.isWarhead((Entity) (Object) this)) cir.setReturnValue(true);
    }
}
