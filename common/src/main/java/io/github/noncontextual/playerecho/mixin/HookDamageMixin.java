package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks.ALLOW_DAMAGE / ALLOW_DEATH / AFTER_DAMAGE / AFTER_DEATH（neoforge_port_p3_multiloader §3.2）：注入点、参数、返回值含义同
 * fabric-entity-events LivingEntityMixin（ALLOW_DEATH 那里的 @Redirect 这里写成 @ModifyExpressionValue，与 Fabric API 自己的那条共存）。
 * 玩家的死亡在 HookPlayerDeathMixin（ServerPlayer.die 不调 super）
 */
@Mixin(value = LivingEntity.class, priority = 500)
public abstract class HookDamageMixin {
    @Shadow
    public abstract boolean isDeadOrDying();

    @Inject(method = "die", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;broadcastEntityEvent(Lnet/minecraft/world/entity/Entity;B)V"))
    private void fakesoldiers$died(DamageSource source, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        Hooks.AFTER_DEATH.forEach(l -> l.accept(self, source));
    }

    @ModifyExpressionValue(method = "hurtServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;isDeadOrDying()Z", ordinal = 1))
    private boolean fakesoldiers$allowDeath(boolean dead, ServerLevel world, DamageSource source, float amount) {
        LivingEntity self = (LivingEntity) (Object) this;
        return dead && Hooks.ALLOW_DEATH.all(l -> l.allowDeath(self, source, amount));
    }

    @Inject(method = "hurtServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;isSleeping()Z"), cancellable = true)
    private void fakesoldiers$allowDamage(ServerLevel world, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!Hooks.ALLOW_DAMAGE.all(l -> l.allowDamage(self, source, amount))) cir.setReturnValue(false);
    }

    @Inject(method = "hurtServer", at = @At("TAIL"))
    private void fakesoldiers$afterDamage(ServerLevel world, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir,
                                          @Local(ordinal = 1) float dealt, @Local(ordinal = 0) boolean blocked) {
        if (isDeadOrDying()) return;
        LivingEntity self = (LivingEntity) (Object) this;
        Hooks.AFTER_DAMAGE.forEach(l -> l.afterDamage(self, source, dealt, amount, blocked));
    }
}
