package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.unit.PortalFollow;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.EndGatewayBlock;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EndGatewayBlock.class)
abstract class EndGatewayFollowMixin {
    @Inject(method = "getPortalDestination", at = @At("RETURN"), cancellable = true)
    private void playerecho$recordPlayerGateway(ServerLevel world, Entity entity, BlockPos pos, CallbackInfoReturnable<TeleportTransition> cir) {
        if (entity instanceof ServerPlayer && cir.getReturnValue() != null)
            cir.setReturnValue(PortalFollow.trackGateway(world, pos, cir.getReturnValue()));
    }
}
