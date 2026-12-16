package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.unit.IdleWatch;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = IdleWatch.class, remap = false)
abstract class IdleObservationMixin {
    @Unique private long gtStart;

    @Inject(method = "tick", at = @At("HEAD"))
    private void start(SoldierHost.Soldier soldier, boolean hold, CallbackInfo ci) {
        if (GtInput.measure && InputSession.debug) gtStart = System.nanoTime();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void end(SoldierHost.Soldier soldier, boolean hold, CallbackInfo ci) {
        if (!GtInput.measure || !InputSession.debug) return;
        GtInput.nanos += System.nanoTime() - gtStart;
        GtInput.calls++;
    }

    @ModifyVariable(method = "tick", at = @At("STORE"), ordinal = 0)
    private String rememberReason(String reason) {
        GtInput.idleReason.put((IdleWatch) (Object) this, reason);
        return reason;
    }

    @Inject(method = "emit", at = @At("TAIL"))
    private static void record(String line, CallbackInfo ci) {
        if (GtInput.tap != null) GtInput.tap.accept(line);
    }
}
