package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.world.HumanSlots;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;

/**
 * 入服人数检查只数真人：checkCanJoin 里唯一一次 players.size() 与 getMaxPlayerCount() 比，减掉兵。
 * 封禁、白名单、canBypassPlayerLimit（op 越过上限）照原版；BotSpawner 出兵直接走 placeNewPlayer，本来就不经过这里
 */
@Mixin(PlayerList.class)
public abstract class PlayerLimitMixin {
    @Shadow @Final private List<ServerPlayer> players;

    @ModifyExpressionValue(method = "canPlayerLogin(Ljava/net/SocketAddress;Lnet/minecraft/server/players/NameAndId;)Lnet/minecraft/network/chat/Component;",
            at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int playerecho$humansOnly(int size) {
        return size - HumanSlots.bots(players);
    }
}
