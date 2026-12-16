package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BaseCommandBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 整 tick 画像 §2.2：命令方块执行（地图的 NPC 大脑、机关；在计划刻 sched 里面） */
@Mixin(BaseCommandBlock.class)
public abstract class TpCommandMixin {
    @Inject(method = "performCommand", at = @At("HEAD"))
    private void playerecho$begin(ServerLevel world, CallbackInfoReturnable<Boolean> cir) {
        if (TickProf.on) TickProf.begin(TickProf.CMDBLOCK);
    }

    @Inject(method = "performCommand", at = @At("RETURN"))
    private void playerecho$end(ServerLevel world, CallbackInfoReturnable<Boolean> cir) {
        if (TickProf.on) TickProf.end(TickProf.CMDBLOCK);
    }
}
