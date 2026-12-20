package io.github.noncontextual.playerecho.bot;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * 出兵（p2 §3.1、§3.5）：同步上线，顺序照 Carpet createFake——构造、placeNewPlayer、再读 playerdata、回到出生点。
 * 调用方不能在实体迭代中（END_SERVER_TICK 或命令上下文）
 */
public final class BotSpawner {
    private BotSpawner() {}

    /** 同名或同 UUID 在线、被封禁、坐标出界时不出（Carpet /player spawn 的同几条拒绝），返回 null */
    public static BotPlayer spawn(MinecraftServer server, GameProfile profile, Vec3 pos, float yaw, ResourceKey<Level> dim) {
        return spawn(server, profile, pos, yaw, 0, dim);
    }

    public static BotPlayer spawn(MinecraftServer server, GameProfile profile, Vec3 pos, float yaw, float pitch, ResourceKey<Level> dim) {
        return spawn(server, profile, pos, yaw, pitch, dim, false, null);
    }

    public static BotPlayer spawn(MinecraftServer server, GameProfile profile, Vec3 pos, float yaw, float pitch, ResourceKey<Level> dim,
                                  boolean spectatorStandby, String displayName) {
        ServerLevel level = server.getLevel(dim);
        PlayerList players = server.getPlayerList();
        BlockPos at = BlockPos.containing(pos);
        String refused = level == null ? "no world " + dim.identifier()
                : players.getPlayerByName(profile.name()) != null ? "name online"
                : players.getPlayer(profile.id()) != null ? "uuid online"
                : players.getBans().isBanned(new NameAndId(profile.id(), profile.name())) ? "banned"
                : !Level.isInSpawnableBounds(at) ? "out of bounds"
                // 待命兵不挂区块票（Staging.noChunkTickets），没人撑着的区块不替它生成
                : spectatorStandby && level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) == null ? "standby chunk not loaded" : null;
        if (refused != null) {
            LogUtils.getLogger().info("[playerecho] [spawn] {} not spawned: {} at {} {}", profile.name(), refused, dim.identifier(), at.toShortString());
            return null;
        }
        BotPlayer bot = new BotPlayer(server, level, profile, ClientInformation.createDefault(), displayName);
        bot.snapTo(pos.x, pos.y, pos.z, yaw, pitch);
        bot.showAllModelParts();
        players.placeNewPlayer(new BotConnection(), bot, new CommonListenerCookie(profile, 0, bot.clientInformation(), false));
        load(players, bot, !spectatorStandby);
        bot.stopRiding();
        bot.teleportTo(level, pos.x, pos.y, pos.z, Set.of(), yaw, pitch, true);
        bot.revive();
        bot.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(0.6);
        if (spectatorStandby) {
            bot.setGameMode(GameType.SPECTATOR);
            bot.getAbilities().flying = true;
            bot.setInvulnerable(true);
        } else {
            bot.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            bot.getAbilities().flying = false;
        }
        players.broadcastAll(new ClientboundRotateHeadPacket(bot, (byte) (bot.yHeadRot * 256 / 360)), level.dimension());
        players.broadcastAll(ClientboundEntityPositionSyncPacket.of(bot), level.dimension());
        bot.showAllModelParts();
        return bot;
    }

    private static void load(PlayerList players, BotPlayer bot, boolean restoreEntities) {
        try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(bot.problemPath(), LogUtils.getLogger())) {
            players.loadPlayerData(bot.nameAndId()).map(tag -> TagValueInput.create(problems, bot.registryAccess(), tag)).ifPresent(in -> {
                bot.load(in);
                if (restoreEntities) {
                    bot.loadAndSpawnEnderPearls(in);
                    bot.loadAndSpawnParentVehicle(in);
                }
            });
        }
    }
}
