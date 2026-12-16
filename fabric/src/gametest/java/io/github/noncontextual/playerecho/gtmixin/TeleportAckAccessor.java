package io.github.noncontextual.playerecho.gtmixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 只在 GameTest：Carpet 假人上线时的传送没有确认，服务端在确认前不处理它的方块交互包；AC-CMD-27 的拉杆一步先替它确认 */
@Mixin(ServerGamePacketListenerImpl.class)
public interface TeleportAckAccessor {
    @Accessor("awaitingPositionFromClient") void fakesoldiers$setPendingPosition(Vec3 pos);
}
