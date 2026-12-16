package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.weapons.TntBombardHooks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * TNT 矿车轰炸（design/tnt_minecart.md §2.3）：原版 TntMinecartEntity.explode 的爆炸照常发生（威力、伤害、粒子、音效、发包不动）；
 * 轰炸的矿车记爆点与威力，地形破坏开关关着时来源类型 TNT → NONE（ServerWorld.createExplosion：NONE = DestructionType.KEEP，只伤实体不炸方块）；
 * 爆炸行为套一层，不破坏发射它的那圈门的方块（§4.4 B；原版传 null 时 ExplosionImpl.makeBehavior 用 EntityExplosionBehavior(矿车)，这里照样先建它再套）
 */
@Mixin(MinecartTNT.class)
public abstract class TntMinecartEntityMixin {
    @WrapOperation(method = "explode", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;explode(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;)V"))
    private void playerecho$bombardExplode(ServerLevel world, Entity source, DamageSource damage, ExplosionDamageCalculator behavior, double x, double y, double z,
                                           float power, boolean fire, Level.ExplosionInteraction type, Operation<Void> original) {
        MinecartTNT cart = (MinecartTNT) (Object) this;
        // shield 先于 explode（explode 把这辆从在飞表里移掉）
        ExplosionDamageCalculator shielded = TntBombardHooks.shield(cart, behavior);
        boolean mine = TntBombardHooks.ours(cart);
        Level.ExplosionInteraction t = TntBombardHooks.explode(cart, power, type);
        ExplosionRules.begin(mine);
        try {
            original.call(world, source, damage, shielded, x, y, z, power, fire, t);
        } finally {
            ExplosionRules.end();
        }
    }
}
