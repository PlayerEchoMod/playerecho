package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.FlightPlanningProbe;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "io.github.noncontextual.playerecho.move.LiftProbe", remap = false)
public abstract class LiftProbeObservationMixin {
    @Inject(method = "goal", at = @At("RETURN"), remap = false)
    private static void observed(ServerPlayer actor, Vec3 leader, long tick, CallbackInfoReturnable<Vec3> result) {
        FlightPlanningProbe.observe(actor, "goal", result.getReturnValue());
    }
}
