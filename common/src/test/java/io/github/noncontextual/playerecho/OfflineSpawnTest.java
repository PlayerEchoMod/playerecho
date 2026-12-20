package io.github.noncontextual.playerecho;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import io.github.noncontextual.playerecho.world.SkinBundle;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserNameToIdResolver;

import static org.junit.jupiter.api.Assertions.*;

/** AC-OFFLINE-SPAWN-1：出任何本模组假人都不在服务端线程按名字联网，离线 UUID 不查 sessionserver */
class OfflineSpawnTest {
    /** 只认缓存、未命中即失败：真实 UserCache 未命中会联网，测试里不许走到那一步 */
    static final class LocalCache implements UserNameToIdResolver {
        final Map<String, NameAndId> byName = new HashMap<>();
        @Override public void add(NameAndId e) { byName.put(e.name().toLowerCase(Locale.ROOT), e); }
        @Override public Optional<NameAndId> get(String name) {
            NameAndId e = byName.get(name.toLowerCase(Locale.ROOT));
            if (e == null) fail("name lookup for " + name + " missed the cache (would hit Mojang)");
            return Optional.of(e);
        }
        @Override public Optional<NameAndId> get(UUID id) {
            return byName.values().stream().filter(e -> e.id().equals(id)).findFirst();
        }
        @Override public void resolveOfflineUsers(boolean offline) {}
        @Override public void save() {}
    }

    @Test void embeddedConnectionIsActiveWithoutMixins() {
        var connection = new io.github.noncontextual.playerecho.bot.BotConnection();
        assertTrue(connection.isConnected());
        assertFalse(connection.isMemoryConnection(), "embedded bots are not integrated-server LocalChannels");
    }

    @Test void managedLooksAreIndependentOfTheDisplayName() {
        var bundle = SkinBundle.get();
        var id = UUID.randomUUID();
        var body = BotProfiles.base("_slicee", id);
        assertNotNull(bundle.profileOverride(body));
        var vanilla = BotProfiles.dress(body, io.github.noncontextual.playerecho.world.SkinCards.Look.NONE, true);
        assertNull(bundle.profileOverride(vanilla));
        var law = new io.github.noncontextual.playerecho.world.SkinCards.Look(null, "LettuceK", "law");
        var look = BotProfiles.dress(body, law, true);
        assertSame(bundle.override("LettuceK", "law"), bundle.profileOverride(look));
        assertNotNull(bundle.profileOverride(look));
        assertEquals("_slicee", ManagedProfile.familyName(look));
        assertSame(bundle.profileOverride(look), bundle.profileOverride(ManagedProfile.withPlayerName(look, "OtherName")));
        var reset = BotProfiles.dress(look, io.github.noncontextual.playerecho.world.SkinCards.Look.NONE, true);
        assertTrue(reset.properties().get("textures").isEmpty());
        assertNull(SkinBundle.era(reset));
        assertNull(bundle.profileOverride(reset));
        assertEquals(id, reset.id());
    }

    /** p2 §3.4：档案在本模组里组好再交 BotSpawner（原 CarpetProfileMixin），不经名字缓存、不查 sessionserver */
    @Test void profileKeepsTheIdAndAddsSkinEraAndMarker() {
        UUID id = NullIds.fresh("Ab3x");
        var troop = io.github.noncontextual.playerecho.world.SkinCards.get().troop("null", "spoke", "soldier");
        assertFalse(ArmyFixtures.nullSkin(BotProfiles.base("Ab3x", id)), "G1.1: the NULL id prefix alone carries no skin");
        var nul = BotProfiles.dress(BotProfiles.base("Ab3x", id), troop, false);
        assertEquals(id, nul.id());
        assertEquals("Ab3x", nul.name());
        assertTrue(ArmyFixtures.nullSkin(nul), "the NULL soldier card wears the signed black skin");
        assertFalse(ManagedProfile.marked(nul));
        assertTrue(ManagedProfile.marked(BotProfiles.dress(BotProfiles.base("Ab3x", id), troop, true)));
        var offline = BotProfiles.dress(BotProfiles.base("Mace_7", UUIDUtil.createOfflinePlayerUUID("Mace_7")), new io.github.noncontextual.playerecho.world.SkinCards.Look(null, "Mace_7", "law"), true);
        assertEquals(UUIDUtil.createOfflinePlayerUUID("Mace_7"), offline.id());
        assertTrue(ManagedProfile.marked(offline));
        assertFalse(offline.properties().get(SkinBundle.ERA_PROPERTY).isEmpty(), "skin era from the pending UnitSpec kit");
    }

    @Test void offlineIdIsTheVanillaOfflineUuidThatCarpetWouldFallBackTo() {
        UUID expected = UUID.nameUUIDFromBytes("OfflinePlayer:_slicee".getBytes(StandardCharsets.UTF_8));
        assertEquals(expected, UUIDUtil.createOfflinePlayerUUID("_slicee"));
        assertEquals(3, UUIDUtil.createOfflinePlayerUUID("Mace_7").version());
        var cache = new LocalCache();
        BotProfiles.precache(cache, "_slicee", UUIDUtil.createOfflinePlayerUUID("_slicee"));
        assertEquals(expected, cache.get("_SLICEE").orElseThrow().id());
    }

    @Test void everyProductionSpawnCommandAndCacheWriteGoesThroughBotProfiles() throws IOException {
        Path root = Path.of("common/src/main/java");
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                if (f.equals(root.resolve("io/github/noncontextual/playerecho/army/BotProfiles.java"))) continue;
                String src = Files.readString(f);
                if (src.contains(" spawn at") || src.contains("nameToIdCache().add(") || src.contains("PlayerConfigEntry.fromNickname(")
                        || src.contains("BotSpawner.spawn("))
                    offenders.add(root.relativize(f).toString());
            }
        }
        assertEquals(List.of(), offenders, "no /player spawn commands; BotSpawner and name-cache entries only through BotProfiles");
        String army = Files.readString(root.resolve("io/github/noncontextual/playerecho/army/NullArmy.java"))
                + Files.readString(root.resolve("io/github/noncontextual/playerecho/army/BotSpawning.java"));
        // docs/design/staggered_spawn.md
        // 上线只有 enlist 一个入口（design/bot_atom_1213.md §2），各出兵方法各调它一次
        assertCallsOnce(army, "boolean enlist", "join(w.getServer(), name, ");
        for (String entry : List.of("boolean register", "boolean spawnPerson", "String spawnAt", "String stageBirth", "boolean spawnSolo")) {
            assertCallsOnce(army, entry, "enlist(");
        }
        assertFalse(army.contains("boolean spawnFighter("));
        assertCallsOnce(army, "StageResult stagePosition", "stageBirth(");
        assertEquals(1, count(army, "PENDING.put("), "PENDING is filled only by enlist");
        assertEquals(2, count(army, "BotProfiles.spawn("), "BotSpawning.join / tick");
        String trial = Files.readString(root.resolve("io/github/noncontextual/playerecho/dev/EndTrial.java"));
        assertEquals(1, count(trial, "BotProfiles.spawn(server, LEADER_NAME, NullIds.fresh(LEADER_NAME)"));
    }

    private static void assertCallsOnce(String source, String declaration, String call) {
        int start = source.lastIndexOf(declaration + "(");
        assertTrue(start >= 0, declaration);
        int end = source.indexOf("\n    }", start);
        assertTrue(end >= 0, declaration);
        assertEquals(1, count(source.substring(start, end), call), declaration + " -> " + call);
    }

    private static int count(String s, String needle) {
        int n = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + 1)) n++;
        return n;
    }

    @Test void resolverAnswersNullAndOfflineIdsLocallyAndDelegatesOnlineIds() {
        UUID nul = NullIds.fresh("resolver_null");
        Optional<?> p = NullIds.localProfile(nul);
        assertNotNull(p);
        assertTrue(p.isPresent());
        assertFalse(ArmyFixtures.nullSkin(NullIds.localProfile(nul).orElseThrow()), "G1.1: skins come from the card in BotProfiles.dress, not the resolver");

        Optional<?> offline = NullIds.localProfile(UUIDUtil.createOfflinePlayerUUID("Mace_3"));
        assertNotNull(offline, "v3 offline UUID must not reach sessionserver");
        assertTrue(offline.isEmpty());

        UUID online = UUID.randomUUID();
        assertEquals(4, online.version());
        assertNull(NullIds.localProfile(online), "real players' v4 UUIDs still go to sessionserver");
        assertNull(NullIds.localProfile(new UUID(NullIds.PREFIX << 32, 1)), "unregistered NULL id keeps the old delegate behaviour");
        assertNull(NullIds.localProfile(null));
    }
}
