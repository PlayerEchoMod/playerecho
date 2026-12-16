package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.3：每个被追踪实体的同步包（位置 / 朝向 / 速度 / 元数据 / 属性 / 装备），兵与其他分开 */
@Mixin(ServerEntity.class)
public abstract class TpTrackerEntryMixin {
    @Shadow
    @Final
    private Entity entity;

    @Inject(method = "sendChanges", at = @At("HEAD"))
    private void playerecho$begin(CallbackInfo ci) {
        if (TickProf.on) TickProf.beginTrack(entity);
    }

    @Inject(method = "sendChanges", at = @At("RETURN"))
    private void playerecho$end(CallbackInfo ci) {
        if (TickProf.on) TickProf.endTrack();
    }
}
