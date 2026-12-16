package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtEvents;
import io.github.noncontextual.playerecho.world.DeathSound;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DeathSound.class, remap = false)
abstract class SoundObservationMixin {
    @Inject(method = "died", at = @At("HEAD"))
    private static void broadcast(LivingEntity entity, CallbackInfo ci) {
        if (DeathSound.on() && entity instanceof ServerPlayer) {
            GtEvents.played++;
            GtEvents.lastRecipients = 0;
        }
    }

    @Inject(method = "send", at = @At("RETURN"))
    private static void sent(CallbackInfo ci) {
        GtEvents.lastRecipients++;
    }
}
