package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.PatrolParticlePackets;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerLevel.class)
public abstract class PatrolParticleObservationMixin {
    @Inject(method = "sendParticles(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/core/particles/ParticleOptions;ZZDDDIDDDD)Z", at = @At("RETURN"))
    private <T extends ParticleOptions> void playerecho$particleDispatch(ServerPlayer recipient, T effect, boolean force, boolean important,
            double x, double y, double z, int count, double dx, double dy, double dz, double speed, CallbackInfoReturnable<Boolean> ci) {
        if (recipient != null) PatrolParticlePackets.accepted(recipient.getUUID(), Boolean.TRUE.equals(ci.getReturnValue()));
    }
}
