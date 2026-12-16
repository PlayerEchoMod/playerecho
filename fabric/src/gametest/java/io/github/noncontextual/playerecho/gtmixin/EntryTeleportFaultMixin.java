package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.EntryTransportFault;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class EntryTeleportFaultMixin {
    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FFZ)Z", at = @At("HEAD"), cancellable = true)
    private void playerecho$rejectEntry(CallbackInfoReturnable<Boolean> ci) {
        if (EntryTransportFault.reject(((ServerPlayer) (Object) this).getUUID())) ci.setReturnValue(false);
    }
}
