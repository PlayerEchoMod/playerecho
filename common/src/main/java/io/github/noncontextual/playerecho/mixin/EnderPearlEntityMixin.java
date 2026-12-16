package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 审计器用：珍珠落地把扔的人传送过去是原版位移（docs/DESCEND.md §4.1），这一 tick 的帧间位移不算违规 */
@Mixin(ThrownEnderpearl.class)
public abstract class EnderPearlEntityMixin {
    /** BF1129 #1：这个珍珠实体第一次 tick 的位置（穿门后原版新建实体，那就是在新维度出门的位置）、onHit 时扔的人所在维度 */
    @org.spongepowered.asm.mixin.Unique private net.minecraft.world.phys.Vec3 playerecho$born;
    @org.spongepowered.asm.mixin.Unique private net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> playerecho$ownerWorld;

    @Inject(method = "tick", at = @At("HEAD"))
    private void fakesoldiers$born(CallbackInfo ci) {
        if (playerecho$born == null) playerecho$born = ((ThrownEnderpearl) (Object) this).position();
    }

    @Inject(method = "onHit", at = @At("HEAD"))
    private void fakesoldiers$ownerWorld(HitResult hit, CallbackInfo ci) {
        playerecho$ownerWorld = ((ThrownEnderpearl) (Object) this).getOwner() instanceof ServerPlayer p ? p.level().dimension() : null;
    }

    /** BF1129 #1：DebugCat.PEARL 开着时记士兵珍珠的出手 / 换维度 */
    @Inject(method = "tick", at = @At("HEAD"))
    private void fakesoldiers$tracePearl(CallbackInfo ci) {
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.PEARL.on) io.github.noncontextual.playerecho.brain.mech.PearlTrace.tick((ThrownEnderpearl) (Object) this);
    }

    /** BF1129 #1：同上，命中 */
    @Inject(method = "onHit", at = @At("HEAD"))
    private void fakesoldiers$tracePearlHit(HitResult hit, CallbackInfo ci) {
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.PEARL.on) io.github.noncontextual.playerecho.brain.mech.PearlTrace.hit((ThrownEnderpearl) (Object) this, hit);
    }

    /** 传送成功之后原版才调 onLanding（EnderPearlEntity.onCollision），挂在这里：没传送的珍珠不豁免（二审 #12） */
    @Inject(method = "onHit", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;resetFallDistance()V"))
    private void fakesoldiers$auditPearl(HitResult hit, CallbackInfo ci) {
        io.github.noncontextual.playerecho.deploy.PearlDeployment.landing((ThrownEnderpearl) (Object) this);
        if (((ThrownEnderpearl) (Object) this).getOwner() instanceof ServerPlayer p) {
            Hooks.observation.pearl(p);
            if (playerecho$ownerWorld != null && !io.github.noncontextual.playerecho.brain.mt.WorldScope.is(p, playerecho$ownerWorld))
                io.github.noncontextual.playerecho.unit.PortalFollow.pearlCrossed(p, playerecho$ownerWorld, playerecho$born);
            io.github.noncontextual.playerecho.brain.perception.PearlTeleports.landed(p.getUUID());
            io.github.noncontextual.playerecho.brain.perception.SoundTape.pearl(p.level(), p, p.getX(), p.getY(), p.getZ(), 24f);
        }
    }
}
