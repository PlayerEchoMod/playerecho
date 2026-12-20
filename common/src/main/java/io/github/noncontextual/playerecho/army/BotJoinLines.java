package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 简化 Bot 进服提示（QUIETJOIN1213，docs/design/quiet_join_1213.md）：开着时本模组 Bot 的进服 / 退出行不进聊天栏，进服改成召唤者动作栏的进度 */
public final class BotJoinLines {
    private BotJoinLines() {}

    /** 开发者面板「简化 Bot 进服提示」，存 devSettings.quietBotJoin：进服行与解散（遣散、送回、清场）的退出行 */
    public static boolean enabled = true;
    /** 开发者面板「简化 Bot 阵亡退出提示」，存 devSettings.quietBotDeath：死了、掉进虚空之后的退出行；默认关 = 照原版显示 */
    public static boolean deathQuiet;
    /** 召唤者 → 这一批已上线几名 */
    private static final Map<UUID, Integer> DONE = new HashMap<>();

    public static void clear() {
        DONE.clear();
    }

    /** 原版要广播这名玩家进服 / 退出时问：true = 不广播 */
    public static boolean quiet(ServerPlayer p) {
        return enabled && Bots.ours(p);
    }

    /** 原版要广播这名 Bot 退出时问：死了（含信物触发坠虚空，BotPlayer.fell）看阵亡开关，其余看进服开关；true = 不广播 */
    public static boolean quietLeft(ServerPlayer p) {
        if (!Bots.ours(p)) return false;
        return p instanceof io.github.noncontextual.playerecho.bot.BotPlayer b && b.fell ? deathQuiet : enabled;
    }

    /** 进服那一行（PlayerList.placeNewPlayer）：quiet 时给召唤者发「生成 名字 n/m」，返回 true = 原版那行不发 */
    public static boolean joined(ServerPlayer bot) {
        if (!quiet(bot)) return false;
        MinecraftServer server = bot.level().getServer();
        String key = ManagedProfile.familyName(bot.getGameProfile());
        UUID to = StagedBots.joinRecipient(key);
        if (to == null) return true;
        int done = DONE.merge(to, 1, Integer::sum), left = StagedBots.joinsLeft(server, to, key);
        if (left == 0) DONE.remove(to);
        ServerPlayer leader = server.getPlayerList().getPlayer(to);
        if (leader != null) LeaderNotify.actionBar(leader, "生成 " + bot.getName().getString() + " " + done + "/" + (done + left));
        return true;
    }
}
