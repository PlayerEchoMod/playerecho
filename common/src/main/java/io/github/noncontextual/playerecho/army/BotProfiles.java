package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.world.ManagedProfile;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.bot.BotSpawner;
import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.mixin.MockNameCacheAccessor;
import io.github.noncontextual.playerecho.mixin.NameCacheAccessor;
import io.github.noncontextual.playerecho.mixin.NameCacheEntryAccessor;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserNameToIdResolver;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * 本模组出的每名兵都经这里（AC-OFFLINE-SPAWN-1，p2 §3.4）：组好档案、交 BotSpawner 同步上线，不按名字或 UUID 联网。
 * precache 只剩数据包士兵（Carpet {@code /player Soldier_n spawn}）用：Carpet 出假人前按名字查名字缓存，未命中就联网
 */
public final class BotProfiles {
    private BotProfiles() {}

    public static void precache(UserNameToIdResolver cache, String name, UUID id) {
        NullIds.markOurs(id);
        cache.add(new NameAndId(id, KitFamilies.playerName(name)));
    }

    public static GameProfile base(String name, UUID id) {
        Optional<GameProfile> local = NullIds.localProfile(id);
        return local != null && local.isPresent() ? local.get() : KitFamilies.playerProfile(new GameProfile(id, name));
    }

    /** 原 CarpetProfileMixin 的改写：皮肤按登记生成时的卡（BotSpawning.pendingSkin），没有登记的按名字的个体卡；受管的打标记 */
    public static GameProfile dress(GameProfile base) {
        String name = ManagedProfile.familyName(base);
        SkinCards.Look look = BotSpawning.pendingSkin(name);
        return dress(base, look != null ? look : SkinCards.get().person(name, null), StagedBots.managesProfile(base));
    }

    public static GameProfile dress(GameProfile base, SkinCards.Look look, boolean managed) {
        GameProfile skinned = KitFamilies.playerProfile(SkinCards.get().apply(base, look, managed));
        String name = ManagedProfile.familyName(base);
        var online = io.github.noncontextual.playerecho.world.OnlineSkins.takePending(name);
        if (online == null && accountLook(look, name)) online = io.github.noncontextual.playerecho.world.AccountSkins.texture(name);
        if (online != null) skinned = io.github.noncontextual.playerecho.world.OnlineSkins.withTexture(skinned, online);
        return managed ? ManagedProfile.mark(skinned) : skinned;
    }

    /**
     * 这张卡是不是「穿同名账号的皮」（Players.account 给的 SkinCards.person(name)）：只有它才套 AccountSkins 的结果；
     * 明写的 vanilla（Look.NONE）、别人的人物皮、表里的皮都不套，哪怕这个名字以前查到过账号皮
     */
    static boolean accountLook(SkinCards.Look look, String name) {
        return look != null && look.skin() == null && look.signed() == null && name != null && name.equalsIgnoreCase(look.person());
    }

    /** 已登记的 Birth 在冻结时解析过本地缓存，排队期间不再换身体。 */
    public static void spawn(MinecraftServer server, String name, UUID id, Vec3 pos, float yaw, Identifier dim) {
        spawnProfile(server, name, id, pos, yaw, dim, null);
    }

    /** look ≠ null：不经 NullArmy 登记的生成（EndTrial）自带卡的皮肤 */
    public static void spawn(MinecraftServer server, String name, UUID id, Vec3 pos, float yaw, Identifier dim, SkinCards.Look look) {
        spawnProfile(server, name, cachedId(server.services().nameToIdCache(), name, id), pos, yaw, dim, look);
    }

    private static void spawnProfile(MinecraftServer server, String name, UUID id, Vec3 pos, float yaw, Identifier dim, SkinCards.Look look) {
        NullIds.markOurs(id);
        GameProfile base = base(name, id);
        GameProfile profile = look == null ? dress(base) : dress(base, look, StagedBots.managesProfile(base));
        BotSpawner.spawn(server, profile, pos, yaw, 0, ResourceKey.create(Registries.DIMENSION, dim),
                Staging.localSpectator() && StagedBots.stagedPending(name), name.equals(profile.name()) ? null : name);
    }

    public static ServerPlayer online(MinecraftServer server, String name) {
        String playerName = KitFamilies.playerName(name);
        ServerPlayer player = server.getPlayerList().getPlayerByName(playerName);
        if (playerName.equals(name)) return player;
        return Bots.ours(player) && ManagedProfile.familyName(player.getGameProfile()).equalsIgnoreCase(name) ? player : null;
    }

    /**
     * 同 Carpet createFake：服务器名字缓存里已有这个名字就用缓存的 UUID（同名再出兵沿用旧身体与 playerdata），没有用 fallback。
     * 只读本地表，不调 get(name)（正式服未命中会联网查 Mojang）；认不出的缓存实现照 fallback
     */
    static UUID cachedId(UserNameToIdResolver cache, String name, UUID fallback) {
        if (cache instanceof NameCacheAccessor c) {
            Object entry = c.fakesoldiers$byName().get(name.toLowerCase(Locale.ROOT));
            if (entry instanceof NameCacheEntryAccessor e && e.fakesoldiers$expires().getTime() > System.currentTimeMillis()) return ownOr(e.fakesoldiers$nameAndId().id(), fallback);
        } else if (cache instanceof MockNameCacheAccessor m) {
            for (NameAndId e : m.fakesoldiers$saved()) if (e.name().equals(name)) return ownOr(e.id(), fallback);
        }
        return fallback;
    }

    // AUXUUID1212
    private static UUID ownOr(UUID cached, UUID fallback) {
        return cached.equals(fallback) || NullIds.ours(cached) ? cached : fallback;
    }
}
