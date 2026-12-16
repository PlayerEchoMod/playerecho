package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.ListenerCount;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** P4c #3：网络处理器在多少个未退役实体追踪器的 listeners 里（ListenerCount） */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ListenerCountMixin implements ListenerCount.Holder {
    @Shadow
    public ServerPlayer player;
    @Unique
    private int playerecho$listening;

    @Override
    public boolean playerecho$counted() {
        return player.getClass() != ServerPlayer.class;
    }

    @Override
    public int playerecho$listening() {
        return playerecho$listening;
    }

    @Override
    public void playerecho$listening(int n) {
        playerecho$listening = n;
    }
}
