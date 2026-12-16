package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * TNT 轨道炮（OrbitalCannon）：带 OrbitalCannon.TAG 的 TNT 照原版爆炸（tntExplodes 关着时原版本来就不炸）；开发者面板「TNT 轨道炮破坏地形」关着时
 * 来源类型 TNT → NONE（只伤实体不动方块），掉落物开关经 ExplosionRules.begin 生效。不带标记的 TNT（玩家放的、发射器点的）原样调用
 */
@Mixin(PrimedTnt.class)
public abstract class TntEntityMixin {
    @WrapOperation(method = "explode", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;explode(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;)V"))
    private void playerecho$orbitalExplode(Level world, Entity source, DamageSource damage, ExplosionDamageCalculator behavior, double x, double y, double z,
                                           float power, boolean fire, Level.ExplosionInteraction type, Operation<Void> original) {
        PrimedTnt tnt = (PrimedTnt) (Object) this;
        if (!tnt.getTags().contains(OrbitalCannon.TAG)) {
            original.call(world, source, damage, behavior, x, y, z, power, fire, type);
            return;
        }
        ExplosionRules.begin(true);
        try {
            original.call(world, source, damage, behavior, x, y, z, power, fire, ExplosionRules.orbitalType(type));
        } finally {
            ExplosionRules.end();
        }
    }
}
