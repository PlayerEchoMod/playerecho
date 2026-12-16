package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.TokenItems;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.animal.allay.Allay;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 玩家右键把信物直接递给悦灵不经过掉落物拾取，绕过「生物捡不起」（army_model_addendum_1115 B5）：这一下不递，信物留在手上 */
@Mixin(Allay.class)
public abstract class AllayTokenMixin {
    @Inject(method = "mobInteract", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noTokenForAllay(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        if (TokenItems.refusedToAllay(player.getItemInHand(hand))) cir.setReturnValue(InteractionResult.FAIL);
    }
}
