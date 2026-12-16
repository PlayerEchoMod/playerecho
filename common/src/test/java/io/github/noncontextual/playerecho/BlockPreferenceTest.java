package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.world.BlockPreference;

import io.github.noncontextual.playerecho.world.ConfigProjection;
import io.github.noncontextual.playerecho.world.ConfigurationScope;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BlockPreferenceTest {
    @TempDir Path dir;
    private static JsonObject json(String source) { return JsonParser.parseString(source).getAsJsonObject(); }

    @Test void oldMissingUnknownAndMalformedValuesUseEndStone() {
        assertEquals(BlockPreference.END_STONE, BlockPreference.read(null));
        for (var value : new com.google.gson.JsonElement[]{JsonNull.INSTANCE, new JsonPrimitive("unknown"),
                new JsonPrimitive("minecraft:tnt"), new JsonPrimitive(1), new JsonPrimitive(true), new JsonArray(), new JsonObject()})
            assertEquals(BlockPreference.END_STONE, BlockPreference.read(value));
        assertNull(BlockPreference.byId("unknown"), "commands must reject an unknown choice rather than save it");
    }

    @Test void eachSupportedPreferenceRoundtripsThroughItsActualSaveCodec() {
        assertEquals(4, BlockPreference.values().length);
        for (var preference : BlockPreference.values()) {
            assertEquals(preference.id, preference.json().getAsString());
            assertEquals(preference, BlockPreference.read(JsonParser.parseString(preference.json().toString())));
        }
        assertEquals("end_stone", BlockPreference.END_STONE.id);
        assertEquals("netherrack", BlockPreference.NETHERRACK.id);
        assertEquals("cobblestone", BlockPreference.COBBLESTONE.id);
        assertEquals("obsidian", BlockPreference.OBSIDIAN.id);
    }

    /** design/block_preference.md §2：按编队表按号存、坏项丢掉不连累别的项、旧档（没有键）= 空表 */
    @Test void squadTableRoundtripsAndDropsOnlyTheBadEntries() {
        assertTrue(BlockPreference.readTable(null, 32).isEmpty());
        assertTrue(BlockPreference.readTable(new JsonArray(), 32).isEmpty());
        JsonObject saved = json("{\"7\":\"obsidian\",\"29\":\"cobblestone\",\"0\":\"netherrack\",\"32\":\"obsidian\",\"-1\":\"obsidian\","
                + "\"x\":\"obsidian\",\"8\":\"tnt\",\"9\":1,\"10\":{}}");
        var table = BlockPreference.readTable(saved, 32);
        assertEquals(java.util.Map.of(7, BlockPreference.OBSIDIAN, 29, BlockPreference.COBBLESTONE, 0, BlockPreference.NETHERRACK), table);
        assertEquals(table, BlockPreference.readTable(JsonParser.parseString(BlockPreference.tableJson(table).toString()), 32));
    }

    @Test void portableProjectionCarriesTheSquadTableWithTheArmyPreference() {
        JsonObject source = json("{\"leaderOrders\":{\"null\":{\"blockPreference\":\"netherrack\",\"squadBlockPreference\":{\"7\":\"obsidian\"},\"members\":{\"bot\":7}}}}");
        JsonObject portable = ConfigProjection.extract(source);
        JsonObject target = json("{\"leaderOrders\":{\"null\":{\"members\":{\"local\":3}}}}");
        ConfigProjection.apply(portable, target);
        JsonObject army = target.getAsJsonObject("leaderOrders").getAsJsonObject("null");
        assertEquals("obsidian", army.getAsJsonObject("squadBlockPreference").get("7").getAsString());
        assertEquals(3, army.getAsJsonObject("members").get("local").getAsInt());
    }

    /** design/block_preference.md §3：编队设置 → 军衔默认 → 全军偏好；不在军队里只有军衔默认 */
    @Test void resolutionOrderIsSquadThenRankThenArmy() {
        var O = BlockPreference.OBSIDIAN; var E = BlockPreference.END_STONE; var C = BlockPreference.COBBLESTONE;
        assertEquals(C, BlockPreference.resolve(true, C, O, E), "the squad setting wins over the general's default");
        assertEquals(O, BlockPreference.resolve(true, null, O, E), "the general's default wins over the always-present army preference");
        assertEquals(E, BlockPreference.resolve(true, null, null, E), "ranks without a default follow the army");
        assertEquals(O, BlockPreference.resolve(false, null, O, null), "outside an army only the rank default applies");
        assertNull(BlockPreference.resolve(false, null, null, null), "a soldier outside any army keeps the legacy any-block selection");
    }

    /**
     * P-83 军衔默认搬进座位（player_layer_1213 §4 第 2 条）：搬前 = faction_kits.json blockPreference.ranks {general: obsidian}，只认 NULL 阵营的兵种键；
     * 搬后每个阵营每个兵种（含人物、外援按 forPerson 落到的兵种）的座位 pathBlock 解析结果与搬前相同
     */
    @Test void seatDefaultsMatchTheOldRankTable() {
        java.util.function.Function<io.github.noncontextual.playerecho.unit.UnitRank, BlockPreference> before =
                r -> "null".equals(r.faction) && "general".equals(r.key) ? BlockPreference.OBSIDIAN : null;
        var ranks = new java.util.ArrayList<io.github.noncontextual.playerecho.unit.UnitRank>();
        var reg = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        for (String faction : reg.factionIds()) {
            ranks.addAll(java.util.List.of(io.github.noncontextual.playerecho.army.NullArmy.Rank.roster(faction)));
            for (var person : io.github.noncontextual.playerecho.army.SquadPersons.of(faction))
                ranks.add(io.github.noncontextual.playerecho.army.NullArmy.Rank.execution(faction, person.spec().placement()));
        }
        for (var spec : io.github.noncontextual.playerecho.army.Auxiliaries.choices())
            ranks.add(io.github.noncontextual.playerecho.army.NullArmy.Rank.execution(io.github.noncontextual.playerecho.brain.data.ContentRegistry.NULL, spec.placement()));
        int generals = 0;
        for (var r : ranks) {
            assertEquals(before.apply(r), BlockPreference.byId(r.pathBlock), r.faction + "/" + r.key);
            if (r.pathBlock != null) generals++;
        }
        assertTrue(generals > 0, "the NULL general keeps obsidian");
    }

    @Test void portableProjectionMovesPreferenceWithoutMovingLiveMembersOrOrders() {
        JsonObject source = json("""
            {"leaderOrders":{"null":{"terrain":false,"blockPreference":"netherrack","members":{"source-bot":1},
              "points":{"source-bot":{"slot":{"world":"source-world","x":1,"y":2,"z":3}}},
              "squads":[{"identity":"source-squad","stance":"active","order":{"type":"hold"}}]}}}
            """);
        JsonObject portable = ConfigProjection.extract(source);
        assertEquals("netherrack", portable.getAsJsonObject("leaderOrders").getAsJsonObject("null").get("blockPreference").getAsString());
        assertFalse(portable.toString().contains("source-bot"));
        assertFalse(portable.toString().contains("source-world"));
        assertFalse(portable.toString().contains("source-squad"));
        JsonObject target = json("""
            {"leaderOrders":{"null":{"terrain":true,"blockPreference":"cobblestone","members":{"local-bot":3},
              "points":{"local-bot":{"world":"local-world"}},"squads":[{"identity":"local-squad","order":{"type":"patrol"}}]}}}
            """);
        ConfigProjection.apply(portable, target);
        JsonObject army = target.getAsJsonObject("leaderOrders").getAsJsonObject("null");
        assertEquals("netherrack", army.get("blockPreference").getAsString());
        assertEquals(3, army.getAsJsonObject("members").get("local-bot").getAsInt());
        assertEquals("local-world", army.getAsJsonObject("points").getAsJsonObject("local-bot").get("world").getAsString());
        assertEquals("local-squad", army.getAsJsonArray("squads").get(0).getAsJsonObject().get("identity").getAsString());
        assertEquals("patrol", army.getAsJsonArray("squads").get(0).getAsJsonObject().getAsJsonObject("order").get("type").getAsString());
    }

    @Test void isolatedAndSharedWorldLoadsKeepTheirOwnRuntimeIdentities() throws Exception {
        Path shared = dir.resolve("config/preferences.json"), aFile = dir.resolve("a.json"), bFile = dir.resolve("b.json");
        JsonObject a = json("{\"leaderOrders\":{\"null\":{\"blockPreference\":\"end_stone\",\"members\":{\"a-bot\":1}}}}");
        ConfigurationScopeTest.isolate(shared);
        var first = new ConfigurationScope(shared, a);
        assertFalse(first.shared());
        a = first.toggle(a, aFile);
        a.getAsJsonObject("leaderOrders").getAsJsonObject("null").addProperty("blockPreference", "netherrack");
        first.save(a);
        JsonObject b = json("{\"leaderOrders\":{\"null\":{\"blockPreference\":\"cobblestone\",\"members\":{\"b-bot\":2}}}}");
        var second = new ConfigurationScope(shared, b);
        assertTrue(second.shared());
        assertEquals("netherrack", b.getAsJsonObject("leaderOrders").getAsJsonObject("null").get("blockPreference").getAsString());
        assertEquals(2, b.getAsJsonObject("leaderOrders").getAsJsonObject("null").getAsJsonObject("members").get("b-bot").getAsInt());
        b = second.toggle(b, bFile);
        assertFalse(second.shared());
        assertEquals("cobblestone", b.getAsJsonObject("leaderOrders").getAsJsonObject("null").get("blockPreference").getAsString());
        JsonObject storedA = JsonParser.parseString(Files.readString(aFile)).getAsJsonObject();
        assertEquals("end_stone", storedA.getAsJsonObject("leaderOrders").getAsJsonObject("null").get("blockPreference").getAsString());
    }
}
