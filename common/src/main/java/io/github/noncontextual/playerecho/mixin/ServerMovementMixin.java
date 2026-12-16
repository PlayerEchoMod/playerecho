package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.mech.ClientMotion;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerMovementMixin {
    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"))
    private void fakesoldiers$travel(ServerPlayer player, MoverType type, Vec3 movement, Operation<Void> original) {
        if (!ClientMotion.reuseTravel(player)) original.call(player, type, movement);
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;jumpFromGround()V"))
    private void fakesoldiers$jump(ServerPlayer player, Operation<Void> original) {
        if (!ClientMotion.replaying(player)) original.call(player);
    }
}
