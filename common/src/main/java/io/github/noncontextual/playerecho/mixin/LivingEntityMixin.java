package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.platform.Hooks;

import io.github.noncontextual.playerecho.army.LeaderTokens;
import io.github.noncontextual.playerecho.army.TotemRecall;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.advancements.criterion.UsedTotemTrigger;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 审计器用：挨打击退、疾跑击退、盾挡下时被拉向对手（takeShieldHit）都走 takeKnockback（受击 tick 起跳统计也挂在这里）；其余三处给伤害来源日志 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
    @Inject(method = {"setYHeadRot", "setItemSlot"}, at = @At("HEAD"))
    private void fakesoldiers$guardLivingWrite(CallbackInfo ci) {
        MtGuard.check("LivingEntity write");
    }

    @Inject(method = "hurtServer", at = @At("HEAD"))
    private void fakesoldiers$guardDamage(CallbackInfoReturnable<Boolean> ci) {
        MtGuard.check("LivingEntity.hurtServer");
    }

    @Inject(method = "knockback", at = @At("HEAD"))
    private void fakesoldiers$auditKnockback(double strength, double x, double z, CallbackInfo ci) {
        Hooks.observation.knockback((LivingEntity) (Object) this, strength, x, z);
    }

    @Inject(method = "getDamageAfterArmorAbsorb", at = @At("RETURN"))
    private void fakesoldiers$damageArmor(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        Hooks.observation.armor((LivingEntity) (Object) this, cir.getReturnValueF());
    }

    @Inject(method = "getDamageAfterMagicAbsorb", at = @At("RETURN"))
    private void fakesoldiers$damageModified(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        Hooks.observation.modified((LivingEntity) (Object) this, cir.getReturnValueF());
    }

    @Inject(method = "setHealth", at = @At("HEAD"))
    private void fakesoldiers$damageHealth(float health, CallbackInfo ci) {
        MtGuard.check("LivingEntity.setHealth");
        Hooks.observation.health((LivingEntity) (Object) this, health);
    }

    @WrapOperation(method = "checkTotemDeathProtection", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/advancements/criterion/UsedTotemTrigger;trigger(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/item/ItemStack;)V"))
    private void fakesoldiers$queueTotemRecall(UsedTotemTrigger criterion, ServerPlayer player, ItemStack used, Operation<Void> original) {
        original.call(criterion, player, used);
        TotemRecall.consumed(player, used);
        LeaderTokens.tokenPopped(player, used);
        LeaderTokens.bossTotemPopped(player, used);
        LeaderTokens.bossTotem(player);
    }

    /** boss 挨致命一击：原版看手里有没有不死图腾之前先把下一枚放进副手（JamatoBoss.refill） */
    @Inject(method = "checkTotemDeathProtection", at = @At("HEAD"))
    private void fakesoldiers$bossTotem(DamageSource source, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ServerPlayer p) LeaderTokens.bossTotem(p);
    }
}
