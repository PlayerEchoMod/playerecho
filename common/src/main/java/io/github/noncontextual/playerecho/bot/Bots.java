package io.github.noncontextual.playerecho.bot;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/** 识别（p2 §3.3，C4 唯一一处）：哪些玩家是本模组的兵、哪些是地图里的 Carpet 假人 */
public final class Bots {
    static final String CARPET_FAKE = "carpet.patches.EntityPlayerMPFake";

    private Bots() {}

    /** 本模组的兵：只有 BotSpawner 造 BotPlayer */
    public static boolean ours(Entity e) {
        return e instanceof BotPlayer;
    }

    /** 地图数据包 /player spawn 的 Carpet 假人（装了 Carpet 时） */
    public static boolean carpetFake(Entity e) {
        return e instanceof ServerPlayer && CARPET_FAKE.equals(e.getClass().getName());
    }

    /** 没有真人客户端的玩家：两者之一 */
    public static boolean serverSide(Entity e) {
        return ours(e) || carpetFake(e);
    }

    /** 送走一名兵（延到 tick 间隙）；不是兵（含 null、Carpet 假人）什么都不做 */
    public static void despawn(ServerPlayer p) {
        if (p instanceof BotPlayer bot) bot.despawn(Component.literal("Killed"));
    }
}
