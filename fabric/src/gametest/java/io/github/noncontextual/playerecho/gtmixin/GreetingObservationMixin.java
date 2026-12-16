package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "io.github.noncontextual.playerecho.army.LeaderGreeting$Cache", remap = false)
abstract class GreetingObservationMixin {
    @Inject(method = "update", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/level/ServerLevel;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"))
    private void scan(int now, CallbackInfo ci) {
        GtInput.greetingScans++;
    }
}
