package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.bot.BotPlayer;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * P-119（docs/design/shield_axe_093.md F8.2）：兵被盾完全挡下一击后速度还原成入口值。真人全挡时原版照样 knockback 但不置 hurtMarked，
 * 客户端收不到速度包所以不动；BotPlayer 的速度在服务端直接生效，不还原就会被挑起后退。完全格挡 = 走到 onBlocked、剩余伤害 ≤ 0、本次没置 hurtMarked
 */
@Mixin(LivingEntity.class)
public abstract class BotShieldStillMixin {
    @Unique private Vec3 fakesoldiers$v0;
    @Unique private boolean fakesoldiers$marked0, fakesoldiers$fullBlock;

    @Inject(method = "hurtServer", at = @At("HEAD"))
    private void fakesoldiers$recordVelocity(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        fakesoldiers$fullBlock = false;
        fakesoldiers$v0 = null;
        if (!((Object) this instanceof BotPlayer bot)) return;
        fakesoldiers$v0 = bot.getDeltaMovement();
        fakesoldiers$marked0 = bot.hurtMarked;
    }

    @Inject(method = "hurtServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/component/BlocksAttacks;onBlocked(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;)V"))
    private void fakesoldiers$blocked(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir,
            @Local(argsOnly = true) float left) {
        fakesoldiers$fullBlock = fakesoldiers$v0 != null && left <= 0;
    }

    @Inject(method = "hurtServer", at = @At("RETURN"))
    private void fakesoldiers$restoreVelocity(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        Vec3 v0 = fakesoldiers$v0;
        boolean full = fakesoldiers$fullBlock;
        fakesoldiers$v0 = null;
        fakesoldiers$fullBlock = false;
        if (v0 == null || !full) return;
        LivingEntity self = (LivingEntity) (Object) this;
        if (!fakesoldiers$marked0 && self.hurtMarked) return;
        self.setDeltaMovement(v0);
    }
}
