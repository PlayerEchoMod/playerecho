package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.FlightPlanningProbe;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "io.github.noncontextual.playerecho.move.FlightRoutes", remap = false)
public abstract class FlightRoutesObservationMixin {
    @Inject(method = "safety", at = @At("RETURN"), remap = false)
    private static void observed(ServerPlayer actor, CallbackInfoReturnable<Vec3> result) {
        FlightPlanningProbe.observe(actor, "safety", result.getReturnValue());
    }
}
