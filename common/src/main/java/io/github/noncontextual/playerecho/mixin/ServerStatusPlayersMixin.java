package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.world.HumanSlots;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;

/**
 * 多人游戏列表的在线人数和玩家样本只数真人：createMetadataPlayers 取的玩家列表换成去掉兵的副本（人数、样本、隐藏在线玩家分支都从它算）。
 * 上限照原版；旧版 ping（LegacyQueryHandler）与 GS4 query 走 getCurrentPlayerCount，不在这里
 */
@Mixin(MinecraftServer.class)
public abstract class ServerStatusPlayersMixin {
    @ModifyExpressionValue(method = "buildPlayerStatus", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;"))
    private List<ServerPlayer> playerecho$humansOnly(List<ServerPlayer> players) {
        return HumanSlots.humans(players);
    }
}
