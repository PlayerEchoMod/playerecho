package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.perception.SoundTape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.LevelEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 4c 听觉：服务端发出的声音记进 SoundTape（docs/SKILLS.md §3.8.3）。传播距离照原版 SoundEvent.getDistanceToTravel */
@Mixin(ServerLevel.class)
public abstract class ServerWorldMixin {
    // ClientPacketListener.handleExplosion plays the sound locally, outside playSeededSound.
    @Inject(method = "explode", at = @At("HEAD"))
    private void playerecho$wind(Entity source, net.minecraft.world.damagesource.DamageSource damage,
                                net.minecraft.world.level.ExplosionDamageCalculator calculator, double x, double y, double z,
                                float radius, boolean fire, net.minecraft.world.level.Level.ExplosionInteraction interaction,
                                net.minecraft.core.particles.ParticleOptions small, net.minecraft.core.particles.ParticleOptions large,
                                net.minecraft.util.random.WeightedList<net.minecraft.core.particles.ExplosionParticleInfo> debris,
                                Holder<SoundEvent> sound, CallbackInfo ci) {
        if (source instanceof net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge charge
                && sound == net.minecraft.sounds.SoundEvents.WIND_CHARGE_BURST)
            SoundTape.wind((ServerLevel) (Object) this, charge.getOwner(), x, y, z, sound.value().getRange(4f));
    }

    @Inject(method = "broadcastDamageEvent", at = @At("HEAD"))
    private void playerecho$flash(Entity entity, net.minecraft.world.damagesource.DamageSource source, CallbackInfo ci) {
        if (entity instanceof net.minecraft.world.entity.LivingEntity living)
            io.github.noncontextual.playerecho.brain.perception.WorldTape.damageEvent(living, ((ServerLevel) (Object) this).getServer().getTickCount());
    }

    @Inject(method = "addEntity", at = @At("HEAD"))
    private void fakesoldiers$guardEntityAdd(CallbackInfoReturnable<Boolean> ci) {
        MtGuard.check("ServerLevel.addEntity");
    }

    @Inject(method = "playSeededSound(Lnet/minecraft/world/entity/Entity;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V", at = @At("HEAD"))
    private void fakesoldiers$hearSound(Entity source, double x, double y, double z, Holder<SoundEvent> sound, SoundSource category,
                                        float volume, float pitch, long seed, CallbackInfo ci) {
        SoundTape.record((ServerLevel) (Object) this, source, x, y, z, volume, sound.value().getRange(volume));
    }

    @Inject(method = "playSeededSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V", at = @At("HEAD"))
    private void fakesoldiers$hearEntitySound(Entity source, Entity entity, Holder<SoundEvent> sound, SoundSource category,
                                              float volume, float pitch, long seed, CallbackInfo ci) {
        // 第一个参数是"不发给谁"（排除的玩家），发出声音的是 entity（0.6.0 一审 #8）
        SoundTape.record((ServerLevel) (Object) this, entity, entity.getX(), entity.getY(), entity.getZ(), volume,
                sound.value().getRange(volume));
    }

    /**
     * 客户端按实体状态播放的声音（服务端不发声音包）：35 = 图腾（ClientPlayNetworkHandler.onEntityStatus 播 ITEM_TOTEM_USE），
     * 3 = 死亡（LivingEntity.handleStatus 播 getDeathSound）。音量按 1、16 格（一审 #9）
     */
    @Inject(method = "broadcastEntityEvent(Lnet/minecraft/world/entity/Entity;B)V", at = @At("HEAD"))
    private void fakesoldiers$hearStatus(Entity entity, byte status, CallbackInfo ci) {
        if (status == 35 || status == 3) SoundTape.record((ServerLevel) (Object) this, entity, entity.getX(), entity.getY(), entity.getZ(), 1f, 16f);
        if (status == 35 && entity instanceof net.minecraft.world.entity.LivingEntity living)
            io.github.noncontextual.playerecho.brain.perception.WorldTape.totemPopped(living, ((ServerLevel) (Object) this).getServer().getTickCount());
    }

    /** 方块破坏的声音由客户端按世界事件 2001 播放（音量约 1、16 格） */
    @Inject(method = "levelEvent(Lnet/minecraft/world/entity/Entity;ILnet/minecraft/core/BlockPos;I)V", at = @At("HEAD"))
    private void fakesoldiers$hearBlockBreak(Entity source, int event, BlockPos pos, int data, CallbackInfo ci) {
        if (event == LevelEvent.PARTICLES_DESTROY_BLOCK) {
            SoundTape.record((ServerLevel) (Object) this, source, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 1f, 16f);
        }
    }
}
