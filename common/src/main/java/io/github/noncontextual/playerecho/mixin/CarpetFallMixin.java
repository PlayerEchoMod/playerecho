package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.world.CarpetFall;
import io.github.noncontextual.playerecho.brain.mech.ClientMotion;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Carpet fall calls handleFall again. Our movement-packet scope and the carpetFakeFall scope must dispatch to vanilla super instead. */
@Pseudo
@Mixin(targets = "carpet.patches.EntityPlayerMPFake")
public abstract class CarpetFallMixin extends ServerPlayer {
    protected CarpetFallMixin(MinecraftServer server, ServerLevel world, GameProfile profile, ClientInformation options) {
        super(server, world, profile, options);
    }

    @Inject(method = {"checkFallDamage", "method_5623"}, at = @At("HEAD"), cancellable = true, remap = false)
    private void fakesoldiers$fall(double height, boolean onGround, BlockState state, BlockPos pos, CallbackInfo ci) {
        if (ClientMotion.replaying(this) || CarpetFall.inVanillaScope(this)) {
            super.checkFallDamage(height, onGround, state, pos);
            ci.cancel();
        }
    }
}
