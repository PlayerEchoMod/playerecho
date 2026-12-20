package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GtInput;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "io.github.noncontextual.playerecho.unit.RangedWork", remap = false)
abstract class UnitObservationMixin {
    @Shadow @Final private BotUnit unit;

    @Inject(method = "loadedHop", at = @At("TAIL"))
    private void hop(ServerPlayer player, Vec3 dir, boolean standOff, int toFire, CallbackInfo ci) {
        var counts = GtInput.hits(unit);
        counts.loadedHops++;
        if (standOff) counts.loadedStandHops++;
    }
}
