package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.mech.VanillaPackets;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** The interacting player is the call's first argument, so the synthetic outer-instance field is not needed (neoforge_port_p3_multiloader §4.1). */
@Mixin(targets = "net.minecraft.server.network.ServerGamePacketListenerImpl$1")
public abstract class EntityInteractionResultMixin {
    @WrapOperation(method = "performInteraction", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl$EntityInteraction;run(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult fakesoldiers$entity(@Coerce Object action, ServerPlayer player, Entity entity, InteractionHand hand, Operation<InteractionResult> original) {
        return VanillaPackets.observe(player, original.call(action, player, entity, hand));
    }
}
