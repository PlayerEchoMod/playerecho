package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.SoldierEquipment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** protocols_1217 §8.1 兵种皮肤池：Bot 的 skin 写数组，出生时按身体 UUID 定一张 */
class SkinPoolTest {
    static final String NAVY = "{\"format\":1,\"name\":\"海军蓝\",\"signed\":{\"value\":\"dGV4dHVyZXM=\",\"signature\":\"c2ln\"}}";

    static String deckhand(String skin) {
        return "{\"format\":1,\"name\":\"码头杂役\",\"naming\":\"harbor:dockhands\",\"kit\":\"preset:troop:null_soldier.spoke\",\"skin\":" + skin
                + ",\"playerecho:\":{\"style\":\"harbor:patrol\",\"proficiency\":\"harbor:trained\"}}";
    }

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void clear() {
        PackFixture.clear();
    }

    private static List<PackDefs.Source> harbor(String skin) {
        var s = new ArrayList<>(PackFixture.sources("harbor"));
        s.add(new PackDefs.Source("harbor", EntryStore.SKINS, "harbor:navy", NAVY));
        s.add(new PackDefs.Source("harbor", EntryStore.BOTS, "harbor:deckhand", deckhand(skin)));
        return s;
    }

    private static String only(String skin) {
        var p = PackFixture.problems(harbor(skin));
        assertEquals(1, p.size(), p.toString());
        return p.getFirst();
    }

    private static JsonArray pool(String... refs) {
        JsonArray a = new JsonArray();
        for (String r : refs) a.add(r);
        return a;
    }

    @Test void sameUuidAlwaysGetsTheSameSkin() {
        var a = pool("preset:null", "preset:vanilla", "preset:account", "harbor:navy");
        var b = JsonParser.parseString(a.toString());
        var rng = new Random(7);
        for (int i = 0; i < 1000; i++) {
            UUID id = new UUID(rng.nextLong(), rng.nextLong());
            String first = BotEntries.poolPick(a, id);
            assertEquals(first, BotEntries.poolPick(a, id));
            assertEquals(first, BotEntries.poolPick(b, new UUID(id.getMostSignificantBits(), id.getLeastSignificantBits())));
        }
        assertNull(BotEntries.poolPick(JsonParser.parseString("\"preset:null\""), UUID.randomUUID()), "不是池 = 不换");
    }

    @Test void picksSpreadEvenlyOverManyUuids() {
        var a = pool("p0", "p1", "p2", "p3");
        var rng = new Random(11);
        // 随机 UUID，与 NullIds 的形状（高 32 位固定前缀、其余连号）各数一遍
        for (int shape = 0; shape < 2; shape++) {
            Map<String, Integer> n = new HashMap<>();
            for (int i = 0; i < 20000; i++) {
                UUID id = shape == 0 ? new UUID(rng.nextLong(), rng.nextLong()) : new UUID(NullIds.PREFIX << 32 | i, i);
                n.merge(BotEntries.poolPick(a, id), 1, Integer::sum);
            }
            assertEquals(4, n.size(), n.toString());
            for (int c : n.values()) assertTrue(c > 4500 && c < 5500, "shape " + shape + ": " + n);
        }
    }

    @Test void everyPoolEntryIsValidatedAtLoadWithItsOwnPath() {
        String file = "harbor data/harbor/playerecho/bots/deckhand.json ";
        assertEquals(file + "$.skin [FIELD] 兵种皮肤池须有 1–256 项，收到 0", only("[]"));
        assertEquals(file + "$.skin[1] [FIELD] 兵种皮肤池的每一项须是一个皮肤引用，收到 3", only("[\"preset:null\",3]"));
        assertEquals(file + "$.skin[1] [FIELD] 兵种皮肤池的每一项须是一个皮肤引用，收到 \"no ref\"", only("[\"preset:null\",\"no ref\"]"));
        assertEquals(file + "$.skin[2] [REF] 找不到 skin harbor:missing", only("[\"preset:null\",\"harbor:navy\",\"harbor:missing\"]"));
        assertEquals(file + "$.skin[0] [REF] 找不到 skin preset:nobody_here", only("[\"preset:nobody_here\"]"));
        assertTrue(only("[\"custom:7\"]").startsWith(file + "$.skin[0] [SCOPE]"), only("[\"custom:7\"]"));
        var big = new JsonArray();
        for (int i = 0; i < 257; i++) big.add("preset:null");
        assertEquals(file + "$.skin [FIELD] 兵种皮肤池须有 1–256 项，收到 257", only(big.toString()));
        // 数组只给 skin：kit 仍只收字符串或带权组
        var kit = PackFixture.problems(List.of(new PackDefs.Source("harbor", EntryStore.BOTS, "harbor:deckhand",
                deckhand("\"preset:null\"").replace("\"kit\":\"preset:troop:null_soldier.spoke\"", "\"kit\":[\"preset:troop:null_soldier.spoke\"]"))));
        assertTrue(kit.stream().anyMatch(l -> l.contains("[FIELD]")), kit.toString());
    }

    @Test void harborPackWithASkinPoolLoadsAndEachBodyKeepsItsSkin() {
        assertEquals(List.of(), PackFixture.apply(harbor("[\"preset:null\",\"preset:vanilla\",\"harbor:navy\",\"preset:null\"]"), Set.of()));
        var bot = Players.Entries.NONE.bot("harbor:deckhand");
        assertTrue(bot.skin().isJsonArray(), "池原样保留，不改写成带权组");
        assertEquals("preset:null", bot.previewSkin());

        var army = LeaderArmy.of(FactionDefs.soloArmyId("gtwire"));
        var spec = RosterFixtures.resolve(Players.player(null, "harbor:deckhand"), Players.Entries.NONE, n -> false, s -> false);
        var born = Players.born(army, spec, null);
        var gear = new SoldierEquipment.Loadout(spec.kit(), List.of(), List.of());
        Set<String> seen = new HashSet<>();
        var rng = new Random(3);
        for (int i = 0; i < 200; i++) {
            UUID id = new UUID(NullIds.PREFIX << 32 | rng.nextInt() & 0xFFFFFFFFL, rng.nextLong());
            var birth = BotSpawning.freeze(null, id, born, 12, gear);
            String want = BotEntries.poolPick(bot.skin(), id);
            String got = birth.born().spec().skin();
            assertEquals(want.startsWith(PresetCatalog.PRESET) ? PresetCatalog.id(want) : want, got);
            assertEquals(got, BotSpawning.freeze(null, id, born, 99, gear).born().spec().skin(), "同一身体再生一次还是同一张");
            if (want.equals("harbor:navy")) assertNotNull(birth.born().look().signed(), "数据包签名皮");
            seen.add(got);
        }
        assertEquals(Set.of("null", "vanilla", "harbor:navy"), seen);
    }

    /**
     * 池只在出生时按 UUID 取一次，之前不做带权抽签（不会因为先抽到 preset:account 就排 Mojang 查询）；
     * 命令明写的 skin 不被池覆盖
     */
    @Test void thePoolIsPickedOnceByUuidAndAnExplicitSkinWins() {
        assertEquals(List.of(), PackFixture.apply(harbor("[\"preset:account\",\"preset:vanilla\"]"), Set.of()));
        var bot = Players.Entries.NONE.bot("harbor:deckhand");
        java.util.List<Runnable> lookups = new ArrayList<>();
        io.github.noncontextual.playerecho.world.AccountSkins.install(new io.github.noncontextual.playerecho.world.AccountSkins.Api() {
            @Override public Map<String, UUID> uuids(List<String> names) { return Map.of(); }
            @Override public com.mojang.authlib.properties.Property textures(UUID account) { return null; }
        }, lookups::add, () -> 0L);
        try {
            var army = LeaderArmy.of(FactionDefs.soloArmyId("gtwire"));
            var pooled = Players.player(null, "harbor:deckhand");
            assertTrue(pooled.skinPool());
            var gear = new SoldierEquipment.Loadout("troop:null_soldier.spoke", List.of(), List.of());
            var rng = new Random(5);
            UUID vanilla = null;
            while (vanilla == null) {
                UUID id = new UUID(NullIds.PREFIX << 32 | rng.nextInt() & 0xFFFFFFFFL, rng.nextLong());
                if ("preset:vanilla".equals(BotEntries.poolPick(bot.skin(), id))) vanilla = id;
            }
            for (int i = 0; i < 20; i++) {
                var spec = RosterFixtures.resolve(pooled, Players.Entries.NONE, n -> false, s -> false);
                assertNull(spec.skin(), "no weighted draw before the body UUID");
                var birth = BotSpawning.freeze(null, vanilla, Players.born(army, spec, null), 12, gear);
                assertEquals("vanilla", birth.born().spec().skin());
            }
            assertTrue(lookups.isEmpty(), "preset:account was never chosen, so Mojang is never asked");

            var explicit = pooled.select("harbor:deckhand", null, null, "harbor:navy", null, null, 0);
            assertFalse(explicit.skinPool());
            var spec = RosterFixtures.resolve(explicit, Players.Entries.NONE, n -> false, s -> false);
            for (int i = 0; i < 20; i++) {
                UUID id = new UUID(NullIds.PREFIX << 32 | rng.nextInt() & 0xFFFFFFFFL, rng.nextLong());
                assertEquals("harbor:navy", BotSpawning.freeze(null, id, Players.born(army, spec, null), 12, gear).born().spec().skin(), "skin harbor:navy is kept");
            }
        } finally {
            io.github.noncontextual.playerecho.world.AccountSkins.clearRuntime();
        }
    }
}
