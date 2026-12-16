package io.github.noncontextual.playerecho.weapons;

import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.level.Level;

/** mixin 包访问包内的 WitherCannon 用的公开入口 */
public final class WitherCannonHooks {
    private WitherCannonHooks() {}

    public static boolean isWarhead(net.minecraft.world.entity.Entity e) {
        return e instanceof WitherSkull && WitherCannon.isWarhead(e);
    }

    public static Level.ExplosionInteraction impact(WitherSkull skull, Level.ExplosionInteraction vanilla) {
        return WitherCannon.impact(skull, vanilla);
    }
}
