package io.github.noncontextual.playerecho.bot;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

/** 兵的假连接（p2 §3.1，照 Carpet FakeClientConnection）：有通道、不收不发 */
public class BotConnection extends Connection {
    public BotConnection() {
        super(PacketFlow.SERVERBOUND);
        // Connection.channelActive installs the channel when the pipeline is registered.
        new EmbeddedChannel(this);
    }

    @Override
    public void setReadOnly() {}

    @Override
    public void handleDisconnection() {}

    @Override
    public void setListenerForServerboundHandshake(PacketListener listener) {}

    @Override
    public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> protocol, T listener) {}

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, Packet<?> packet) {}

    @Override
    public void send(Packet<?> packet) {}

    @Override
    public void send(Packet<?> packet, ChannelFutureListener listener) {}

    @Override
    public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) {}
}
