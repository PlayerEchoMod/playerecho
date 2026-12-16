package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.platform.Hooks;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 审计器用：互相推挤（tickCramming → pushAwayFrom）发生在哪一方的 tick 都记到兵身上 */
@Mixin(Entity.class)
public abstract class EntityMixin {
    @Inject(method = {"setPosRaw", "setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V", "setYRot", "setXRot", "setRemoved", "hurt"}, at = @At("HEAD"))
    private void fakesoldiers$guardEntityWrite(CallbackInfo ci) {
        MtGuard.check("Entity write");
    }

    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"))
    private void fakesoldiers$auditPush(Entity other, CallbackInfo ci) {
        Hooks.observation.push((Entity) (Object) this, other);
    }

    /**
     * 实体掉出世界底部、原版移除它的那一处（活体另有自己的版本，不经过这里）：信物的掉落物记成待归还（design/army_model.md S3.4）。
     * 只挂这一处，不用通用的实体移除事件：掉落物被捡起、被漏斗吸走、过传送门、区块卸载都会触发移除，区分不干净。
     * 成本：只在实体已经掉到世界底部以下 64 格时一次类型判断
     */
    @Inject(method = "onBelowWorld", at = @At("HEAD"))
    private void fakesoldiers$tokenFellIntoVoid(CallbackInfo ci) {
        io.github.noncontextual.playerecho.army.TokenItems.fellIntoVoid((Entity) (Object) this);
    }
}
