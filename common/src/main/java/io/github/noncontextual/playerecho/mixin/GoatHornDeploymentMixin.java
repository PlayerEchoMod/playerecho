package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.HornControl;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.InstrumentItem;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(InstrumentItem.class)
public abstract class GoatHornDeploymentMixin {
    @Inject(method = "use", at = @At("RETURN"))
    private void playerecho$blow(Level world, Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> ci) {
        if (!world.isClientSide() && ci.getReturnValue().consumesAction() && player instanceof ServerPlayer serverPlayer)
            HornControl.afterBlow(serverPlayer, hand, player.getItemInHand(hand));
    }
}
