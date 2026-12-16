package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks.ENTITY_LOAD / ENTITY_UNLOAD（neoforge_port_p3_multiloader §3.2）：注入点同 fabric-lifecycle-events ServerWorldServerEntityHandlerMixin
 * （开始追踪 TAIL、结束追踪 HEAD）。世界取实体自己的 level()：那里用的外层实例字段是合成成员，两个加载器下名字不同（§4.1）
 */
@Mixin(targets = "net.minecraft.server.level.ServerLevel$EntityCallbacks", priority = 500)
public abstract class HookEntityMixin {
    @Inject(method = "onTrackingStart(Lnet/minecraft/world/entity/Entity;)V", at = @At("TAIL"))
    private void fakesoldiers$load(Entity entity, CallbackInfo ci) {
        if (entity.level() instanceof ServerLevel w) Hooks.ENTITY_LOAD.forEach(l -> l.accept(entity, w));
    }

    @Inject(method = "onTrackingEnd(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"))
    private void fakesoldiers$unload(Entity entity, CallbackInfo ci) {
        if (entity.level() instanceof ServerLevel w) Hooks.ENTITY_UNLOAD.forEach(l -> l.accept(entity, w));
    }
}
