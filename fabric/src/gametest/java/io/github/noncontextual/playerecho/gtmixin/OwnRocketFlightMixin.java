package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.OwnRocketFlightProbe;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observation only: no input, movement, projectile or ownership mutation. */
@Mixin(targets="io.github.noncontextual.playerecho.input.InputTick",remap=false)
public abstract class OwnRocketFlightMixin {
    @Inject(method="head",at=@At("HEAD"),remap=false)
    private static void before(ServerPlayer p,@Coerce Object in,CallbackInfo ci){OwnRocketFlightProbe.beforeHead(p);io.github.noncontextual.playerecho.NetRecoveryFlightProbe.beforeHead(p);}
    @Inject(method="head",at=@At("RETURN"),remap=false)
    private static void afterHead(ServerPlayer p,@Coerce Object in,CallbackInfo ci){OwnRocketFlightProbe.afterHead(p,in);io.github.noncontextual.playerecho.NetRecoveryFlightProbe.afterHead(p,in);}
    @Inject(method="tail",at=@At("RETURN"),remap=false)
    private static void afterTail(ServerPlayer p,@Coerce Object in,CallbackInfo ci){OwnRocketFlightProbe.afterTail(p,in);}
}
