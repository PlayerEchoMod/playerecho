package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.OwnRocketFlightProbe;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes actual native projectile scheduling; never alters movement, lifetime or ownership. */
@Mixin(FireworkRocketEntity.class)
public abstract class OwnRocketTickMixin {
    @Inject(method="tick",at=@At("HEAD"))
    private void beforeTick(CallbackInfo ci){OwnRocketFlightProbe.beforeRocketTick((FireworkRocketEntity)(Object)this);}
    @Inject(method="tick",at=@At("RETURN"))
    private void afterTick(CallbackInfo ci){OwnRocketFlightProbe.afterRocketTick((FireworkRocketEntity)(Object)this);}
}
