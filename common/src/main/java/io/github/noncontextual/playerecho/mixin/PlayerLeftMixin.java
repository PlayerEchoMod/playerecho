package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.TokenItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 玩家离开服务器（下线、被踢、关服）的那一处，在原版存他的档、把他移出世界之前：这时背包还在，判一次「下线时带着信物」。
 * 不用 Fabric 的断线事件：那个事件挂在网络连接上，兵（BotPlayer）没有真连接、不触发，而且连接断开可能在网络线程上报
 */
@Mixin(PlayerList.class)
public abstract class PlayerLeftMixin {
    @Inject(method = "remove", at = @At("HEAD"))
    private void fakesoldiers$tokenAtLogout(ServerPlayer player, CallbackInfo ci) {
        TokenItems.playerLeft(player);
    }
}
