package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;

import io.github.noncontextual.playerecho.world.ConfigurationScope;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MultiplayerPreferenceScopeTest {
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final String NULL = LeaderArmy.ROOT_KEYED;
    @TempDir Path dir;

    @Test void fourWeaponProfilesSurviveInterleavedWritesAndDiskReload() throws Exception {
        Path profile = dir.resolve("config-scope.json"), worldFile = dir.resolve("world.json");
        ConfigurationScopeTest.isolate(profile);
        JsonObject world = new JsonObject();
        var scope = new ConfigurationScope(profile, world);
        weapons(world, ALICE, NULL, 101, 1);
        weapons(world, BOB, "nether", 204, 4);
        weapons(world, ALICE, "nether", 102, 2);
        weapons(world, BOB, NULL, 203, 3);
        var oldAlice = world.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(ALICE.toString());
        var oldBob = world.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(BOB.toString())
                .getAsJsonObject(StrikeStore.ARMIES).getAsJsonObject("nether");
        oldAlice.getAsJsonObject("cannon").addProperty("blocks", "keep");
        oldBob.getAsJsonObject("cannon").addProperty("blocks", "keep");
        scope.persist(world, worldFile);

        JsonObject reloaded = read(worldFile);
        var next = new ConfigurationScope(profile, reloaded);
        assertWeapons(reloaded, ALICE, NULL, 101, 1);
        assertWeapons(reloaded, ALICE, "nether", 102, 2);
        assertWeapons(reloaded, BOB, NULL, 203, 3);
        assertWeapons(reloaded, BOB, "nether", 204, 4);
        weapons(reloaded, ALICE, NULL, 105, 5);
        weapons(reloaded, BOB, "nether", 206, 6);
        next.persist(reloaded, worldFile);

        reloaded = read(worldFile);
        var alice = reloaded.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(ALICE.toString());
        var bob = reloaded.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(BOB.toString())
                .getAsJsonObject(StrikeStore.ARMIES).getAsJsonObject("nether");
        assertFalse(alice.getAsJsonObject("cannon").has("blocks"));
        assertFalse(bob.getAsJsonObject("cannon").has("blocks"));
        assertWeapons(reloaded, ALICE, NULL, 105, 5);
        assertWeapons(reloaded, ALICE, "nether", 102, 2);
        assertWeapons(reloaded, BOB, NULL, 203, 3);
        assertWeapons(reloaded, BOB, "nether", 206, 6);
    }

    @Test void sharingMovesArmyAndDevRulesWhileWeaponProfilesAndMembersStayInTheirWorld() throws Exception {
        Path profile = dir.resolve("config-scope.json"), first = dir.resolve("first.json"), second = dir.resolve("second.json");
        ConfigurationScopeTest.isolate(profile);
        JsonObject a = rules(true, "first-bot");
        weapons(a, ALICE, NULL, 10, 1);
        weapons(a, BOB, "nether", 20, 2);
        var source = new ConfigurationScope(profile, a);
        source.toggle(a, first);

        JsonObject b = rules(false, "second-bot");
        weapons(b, ALICE, NULL, 30, 3);
        weapons(b, BOB, "nether", 40, 4);
        var shared = new ConfigurationScope(profile, b);
        assertRules(b, true, "second-bot");
        assertWeapons(b, ALICE, NULL, 30, 3);
        assertWeapons(b, BOB, "nether", 40, 4);
        shared.persist(b, second);
        b = read(second);
        var restarted = new ConfigurationScope(profile, b);
        assertRules(b, true, "second-bot");
        b = restarted.toggle(b, second);
        assertRules(b, false, "second-bot");
        assertWeapons(b, ALICE, NULL, 30, 3);
        assertWeapons(b, BOB, "nether", 40, 4);
        assertWeapons(read(first), ALICE, NULL, 10, 1);
        assertWeapons(read(first), BOB, "nether", 20, 2);
    }

    private static void weapons(JsonObject world, UUID player, String army, int count, int batch) {
        var s = StrikeStore.read(world, player, army);
        s.cannon.counts.put(WitherCannonPattern.Pattern.DISC, count);
        s.tnt.batch = batch;
        StrikeStore.write(world, player, army, s);
    }

    private static void assertWeapons(JsonObject world, UUID player, String army, int count, int batch) {
        var s = StrikeStore.read(world, player, army);
        assertEquals(count, s.cannon.count(WitherCannonPattern.Pattern.DISC));
        assertEquals(batch, s.tnt.batch);
    }

    private static JsonObject rules(boolean dig, String member) {
        String json = """
            {"devSettings":{"explosionCannonTerrain":%s,"explosionTntTerrain":%s},
             "leaderOrders":{"null":{"squadDig":{"1":%s},"squadPlace":{"1":%s},"members":{"%s":1}},
                             "nether":{"squadDig":{"1":%s},"squadPlace":{"1":%s}}}}
            """.formatted(dig, !dig, dig, !dig, member, !dig, dig);
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static void assertRules(JsonObject world, boolean dig, String member) {
        var dev = world.getAsJsonObject("devSettings");
        assertEquals(dig, dev.get("explosionCannonTerrain").getAsBoolean());
        assertEquals(!dig, dev.get("explosionTntTerrain").getAsBoolean());
        var armies = world.getAsJsonObject("leaderOrders");
        var nul = armies.getAsJsonObject(NULL);
        var nether = armies.getAsJsonObject("nether");
        assertEquals(dig, nul.getAsJsonObject("squadDig").get("1").getAsBoolean());
        assertEquals(!dig, nul.getAsJsonObject("squadPlace").get("1").getAsBoolean());
        assertEquals(!dig, nether.getAsJsonObject("squadDig").get("1").getAsBoolean());
        assertEquals(dig, nether.getAsJsonObject("squadPlace").get("1").getAsBoolean());
        assertEquals(java.util.Set.of(member), nul.getAsJsonObject("members").keySet());
    }

    private static JsonObject read(Path path) throws Exception {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }
}
