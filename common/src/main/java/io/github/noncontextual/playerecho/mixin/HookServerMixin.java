package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.CommonEvents;
import io.github.noncontextual.playerecho.platform.Hooks;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks.AFTER_SAVE 与关服时的卸载事件（neoforge_port_p3_multiloader §3.2）：注入点同 fabric-lifecycle-events MinecraftServerMixin
 * 的 endSave（saveAllChunks TAIL）与 onUnloadWorldAtShutdown（stopServer 里每个 ServerLevel.close 之前）
 */
@Mixin(value = MinecraftServer.class, priority = 500)
public abstract class HookServerMixin {
    @Inject(method = "saveAllChunks", at = @At("TAIL"))
    private void fakesoldiers$afterSave(boolean suppressLogs, boolean flush, boolean force, CallbackInfoReturnable<Boolean> cir) {
        MinecraftServer server = (MinecraftServer) (Object) this;
        Hooks.AFTER_SAVE.forEach(l -> l.afterSave(server, flush, force));
    }

    @Inject(method = "stopServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;close()V"))
    private void fakesoldiers$worldClosing(CallbackInfo ci, @Local ServerLevel world) {
        CommonEvents.worldClosing(world);
    }
}
