package io.github.noncontextual.playerecho;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.bot.BotSpawner;
import io.github.noncontextual.playerecho.bot.Bots;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.UUID;

/**
 * 测试里的玩家替身（p2 §3.9）：生成、送走都走 BotPlayer，同步上线，档案照兵的组法（BotProfiles.profile），UUID 默认离线 UUID。
 * 还要 Carpet 的（/player 名 动作、地图 Carpet 假人）在测试开头 requireCarpet
 */
public final class GtBots {
    private GtBots() {}

    static ServerPlayer spawn(MinecraftServer server, String name, Vec3 at, float yaw, float pitch, Identifier dim) {
        return spawn(server, name, UUIDUtil.createOfflinePlayerUUID(name), at, yaw, pitch, dim);
    }

    static ServerPlayer spawn(MinecraftServer server, String name, UUID id, Vec3 at, float yaw, float pitch, Identifier dim) {
        return BotSpawner.spawn(server, ArmyFixtures.profile(name, id), at, yaw, pitch, ResourceKey.create(Registries.DIMENSION, dim));
    }

    /** 送走一名 BotPlayer；地图 Carpet 假人用 Carpet 的 /player kill；都不是什么都不做 */
    static void kill(MinecraftServer server, String name) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        if (Bots.carpetFake(p)) server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "player " + name + " kill");
        else Bots.despawn(p);
    }

    static boolean carpet() {
        return FabricLoader.getInstance().isModLoaded("carpet");
    }

    /** 没装 Carpet 时记一行、直接算过并返回 false（调用方 return） */
    static boolean requireCarpet(GameTestHelper ctx) {
        if (carpet()) return true;
        SoldierGameTests.log("skipped without Carpet at %s", ctx.absolutePos(net.minecraft.core.BlockPos.ZERO));
        ctx.succeed();
        return false;
    }

    /** 地图数据包出的 Carpet 假人（/player spawn）：carpetFakeFall、Crit Fix 这类只管 Carpet 假人的测试用；调用方先 requireCarpet */
    static void spawnCarpet(GameTestHelper ctx, String name, UUID id, Vec3 rel, float yaw) {
        MinecraftServer server = ctx.getLevel().getServer();
        server.services().nameToIdCache().add(new NameAndId(id, name));
        Vec3 at = ctx.absoluteVec(rel);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), String.format(Locale.ROOT,
                "player %s spawn at %.2f %.2f %.2f facing %.0f 0 in %s in survival", name, at.x, at.y, at.z, yaw, ctx.getLevel().dimension().identifier()));
    }
}
