package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.5：Carpet 每 tick 的全局钩子（CarpetServer.tick：HUD、规则、脚本事件、扩展）；没装 Carpet 时不生效 */
@Pseudo
@Mixin(targets = "carpet.CarpetServer", remap = false)
public abstract class TpCarpetServerMixin {
    @Inject(method = "tick", at = @At("HEAD"), remap = false)
    private static void playerecho$begin(MinecraftServer server, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.CARPET_TICK);
    }

    @Inject(method = "tick", at = @At("RETURN"), remap = false)
    private static void playerecho$end(MinecraftServer server, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.CARPET_TICK);
    }
}
