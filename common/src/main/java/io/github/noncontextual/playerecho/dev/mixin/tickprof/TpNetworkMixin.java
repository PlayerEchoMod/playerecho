package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.3：网络处理器的 tick（真人的 playerTick 在这里面）；假人的连接若也被 tick 会记进 net_fake */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class TpNetworkMixin {
    @Shadow
    public ServerPlayer player;
    @Unique
    private int playerecho$col = -1;

    @Inject(method = "tick", at = @At("HEAD"))
    private void playerecho$begin(CallbackInfo ci) {
        if (!TickProf.on) return;
        playerecho$col = TickProf.playerCol(player, TickProf.NET_FAKE, TickProf.NET_REAL);
        if (playerecho$col < 0) playerecho$col = TickProf.NET_FAKE;
        TickProf.begin(playerecho$col);
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void playerecho$end(CallbackInfo ci) {
        if (TickProf.on && playerecho$col >= 0) TickProf.end(playerecho$col);
        playerecho$col = -1;
    }
}
