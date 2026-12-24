package io.github.noncontextual.playerecho.bot;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;

import java.util.Set;

/** 兵的包处理器（p2 §3.1，照 Carpet NetHandlerPlayServerFake）：handle* 全用原版，发出的包丢弃 */
public class BotListener extends ServerGamePacketListenerImpl {
    private boolean disconnected;

    public BotListener(MinecraftServer server, Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
        super(server, connection, player, cookie);
    }

    @Override
    public void send(Packet<?> packet) {}

    /** 两个重载都在这里丢包，不进加载器改过的 send（neoforge_port_p3_multiloader §4.5）；终结包照原版走，保留原版的 close() */
    @Override
    public void send(Packet<?> packet, ChannelFutureListener listener) {
        if (packet.isTerminal()) super.send(packet, listener);
    }

    /** 阵亡与回合清理可能同 tick 排队，重复登录还会立即断开。原版退服清理和广播只能执行一次。 */
    @Override
    public void onDisconnect(DisconnectionDetails details) {
        if (disconnected) return;
        disconnected = true;
        super.onDisconnect(details);
    }

    @Override
    public void disconnect(Component reason) {
        if (reason.getContents() instanceof TranslatableContents t
                && ("multiplayer.disconnect.idling".equals(t.getKey()) || "multiplayer.disconnect.duplicate_login".equals(t.getKey())))
            ((BotPlayer) player).despawn(reason);
    }

    @Override
    public void teleport(PositionMoveRotation to, Set<Relative> relatives) {
        super.teleport(to, relatives);
        if (player.level().getPlayerByUUID(player.getUUID()) != null) {
            resetPosition();
            player.level().getChunkSource().move(player);
        }
    }
}
