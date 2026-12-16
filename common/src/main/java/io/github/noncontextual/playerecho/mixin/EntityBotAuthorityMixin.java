package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.bot.BotPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** p2 §3.1：兵驾驶的载具由服务端模拟（Carpet EntityMixin.isFakePlayer；兵自身照原版） */
@Mixin(Entity.class)
public abstract class EntityBotAuthorityMixin {
    @Inject(method = "isLocalInstanceAuthoritative", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$botDriven(CallbackInfoReturnable<Boolean> cir) {
        Entity self = (Entity) (Object) this;
        if (self.getControllingPassenger() instanceof BotPlayer && !self.level().isClientSide()) cir.setReturnValue(true);
    }
}
