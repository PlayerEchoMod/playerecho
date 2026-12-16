package io.github.noncontextual.playerecho.world;

import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * 服务器人数上限只数真人（作者 11-05「假人能不能不占用服务器人数上限」）。兵 = 档案带 BotNames 标记的玩家：
 * BotProfiles.profile 组兵的档案时打上、在线全程不变，比 NullArmy.unitOf 早（上线中的兵也算）。普通 Carpet /player 假人不带标记，照旧占位。
 * 只管入服人数检查（PlayerLimitMixin）和服务器列表人数/样本（ServerStatusPlayersMixin）；兵仍是玩家列表里的真实玩家，Tab、命令、计分板不变
 */
public final class HumanSlots {
    private HumanSlots() {}

    public static boolean bot(Player p) {
        return ManagedProfile.marked(p.getGameProfile());
    }

    public static int bots(List<ServerPlayer> players) {
        int n = 0;
        for (var p : players) if (bot(p)) n++;
        return n;
    }

    /** 去掉兵的只读副本；没有兵时原样返回 */
    public static List<ServerPlayer> humans(List<ServerPlayer> players) {
        return bots(players) == 0 ? players : players.stream().filter(p -> !bot(p)).toList();
    }
}
