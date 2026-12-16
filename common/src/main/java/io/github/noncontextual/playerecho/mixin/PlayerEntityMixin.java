package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.army.LeaderSwing;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 伤害来源日志（DamageLog）：玩家的 applyDamage 是 PlayerEntity 覆写的那份；兵左键出手时自身的 ×0.6 减速；首领左键攻击的目标（LeaderSwing） */
@Mixin(Player.class)
public abstract class PlayerEntityMixin {
    /** 服务端对攻击方速度的修改不会下发给真人客户端；兵左键出手时的这次减速改由 BotInput.click 按客户端规则施加 */
    @WrapOperation(method = "causeExtraKnockback",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void fakesoldiers$attackerSlowdown(Player self, Vec3 v, Operation<Void> original) {
        if (!BotInput.clientSideSlowdown(self)) original.call(self, v);
    }

    @Inject(method = "attack", at = @At("HEAD"))
    private void fakesoldiers$swing(Entity target, CallbackInfo ci) {
        LeaderSwing.attacked((Player) (Object) this, target);
    }

    @Inject(method = "actuallyHurt", at = @At("HEAD"))
    private void fakesoldiers$damageBegin(ServerLevel world, DamageSource source, float amount, CallbackInfo ci) {
        Hooks.observation.damageBegin((LivingEntity) (Object) this, source, amount);
        LeaderSwing.hurt((Player) (Object) this, source);
    }

    @Inject(method = "actuallyHurt", at = @At("RETURN"))
    private void fakesoldiers$damageEnd(ServerLevel world, DamageSource source, float amount, CallbackInfo ci) {
        Hooks.observation.damageEnd((LivingEntity) (Object) this);
    }
}
