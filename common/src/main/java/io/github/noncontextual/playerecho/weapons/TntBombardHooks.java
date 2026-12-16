package io.github.noncontextual.playerecho.weapons;

import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;

/** mixin 包访问包内的 TntBombard 用的公开入口 */
public final class TntBombardHooks {
    private TntBombardHooks() {}

    public static ExplosionDamageCalculator shield(MinecartTNT cart, ExplosionDamageCalculator vanilla) {
        return TntBombard.shield(cart, vanilla);
    }

    public static boolean ours(MinecartTNT cart) {
        return TntBombard.isOurs(cart);
    }

    public static Level.ExplosionInteraction explode(MinecartTNT cart, float power, Level.ExplosionInteraction vanilla) {
        return TntBombard.explode(cart, power, vanilla);
    }
}
