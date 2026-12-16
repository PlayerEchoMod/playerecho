package io.github.noncontextual.playerecho.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The correction packet's own position/id, which the bot's fake connection (BotListener) discards. */
@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerPlayNetworkHandlerAccessor {
    @Accessor("awaitingPositionFromClient") Vec3 fakesoldiers$pendingPosition();
    @Accessor("awaitingTeleport") int fakesoldiers$teleportId();
}
