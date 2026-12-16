package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hooks.AFTER_DEATH 的玩家一侧：注入点同 fabric-entity-events ServerPlayerMixin.notifyDeath（die TAIL） */
@Mixin(value = ServerPlayer.class, priority = 500)
public abstract class HookPlayerDeathMixin {
    @Inject(method = "die", at = @At("TAIL"))
    private void fakesoldiers$died(DamageSource source, CallbackInfo ci) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        Hooks.AFTER_DEATH.forEach(l -> l.accept(self, source));
    }
}
