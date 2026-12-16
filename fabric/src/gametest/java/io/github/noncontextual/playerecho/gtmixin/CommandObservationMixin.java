package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtEvents;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LeaderDispatcher.class, remap = false)
abstract class CommandObservationMixin {
    @Inject(method = "dispatch", at = @At("HEAD"))
    private static void dispatched(LeaderDispatcher.Issuer issuer, LeaderDispatcher.Action action, CallbackInfoReturnable<?> result) {
        GtEvents.record(action);
    }

    @Inject(method = "armies", at = @At("HEAD"))
    private static void checked(CallbackInfoReturnable<?> result) {
        GtEvents.authCalls++;
    }
}
