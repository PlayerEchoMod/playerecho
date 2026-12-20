package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.unit.PortalFollow;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NetherPortalBlock.class)
abstract class NetherPortalReturnMixin {
    @Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
    private void playerecho$routeGateNetwork(ServerLevel world, Entity entity, BlockPos pos, CallbackInfoReturnable<TeleportTransition> cir) {
        if (!world.getBlockState(pos).is(Blocks.NETHER_PORTAL)) {
            cir.setReturnValue(null);
            return;
        }
        var net = io.github.noncontextual.playerecho.deploy.GateNetwork.decide(world, entity, pos);
        if (net.handled()) cir.setReturnValue(net.transition());
        else if (entity instanceof net.minecraft.server.level.ServerPlayer p && io.github.noncontextual.playerecho.bot.Bots.serverSide(p)
                && io.github.noncontextual.playerecho.unit.PortalChunks.loading(world, p)) cir.setReturnValue(null);
    }

    @Inject(method = "getPortalDestination", at = @At("RETURN"), cancellable = true)
    private void playerecho$recordSuccessfulReturnGate(ServerLevel world, Entity entity, BlockPos pos, CallbackInfoReturnable<TeleportTransition> cir) {
        if (cir.getReturnValue() != null) cir.setReturnValue(PortalFollow.trackNether(world, entity, pos, cir.getReturnValue()));
    }
}
