package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;

import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** 凋零轨道炮 / TNT 矿车的爆炸：开发者面板爆炸破坏页的「掉落物」关着时，被炸方块不生成掉落物（ExplosionRules） */
@Mixin(ServerExplosion.class)
public abstract class ExplosionImplMixin {
    // 爆炸（含风弹）直接加速度，不经过审计器已有的 takeKnockback 钩子。
    @WrapOperation(method = "hurtEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;push(Lnet/minecraft/world/phys/Vec3;)V"))
    private void playerecho$auditExplosion(Entity entity, Vec3 impulse, Operation<Void> original) {
        Hooks.observation.impulse(entity, impulse.horizontalDistance());
        original.call(entity, impulse);
    }

    @WrapOperation(method = "interactWithBlocks", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/Block;popResource(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/item/ItemStack;)V"))
    private void playerecho$explosionDrops(Level world, BlockPos pos, ItemStack stack, Operation<Void> original) {
        if (ExplosionRules.dropAllowed()) original.call(world, pos, stack);
    }
}
