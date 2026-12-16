package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.ServerFunctionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.1：数据包的 tick 函数（地图的 #minecraft:tick） */
@Mixin(ServerFunctionManager.class)
public abstract class TpFunctionsMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void playerecho$begin(CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.FUNCTIONS);
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void playerecho$end(CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.FUNCTIONS);
    }
}
