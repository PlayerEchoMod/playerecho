package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.world.PlayerStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static io.github.noncontextual.playerecho.army.EntryStore.*;
import static org.junit.jupiter.api.Assertions.*;

class DefinitionTest {
    private static final UUID A = new UUID(1, 2), B = new UUID(1, 3);
    private static final String SOLDIER = "preset:troop:null_soldier.spoke";
    private static final String SOLDIER_PROF = "preset:troop:null_soldier";
    private final SharePackFixture packs = new SharePackFixture(null);
    @TempDir Path dir;

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static BotEntries.Bot bot(String name, String style) {
        return new BotEntries.Bot(name, null, "preset:alnum", new JsonPrimitive(SOLDIER),
                new JsonPrimitive("preset:vanilla"), style, SOLDIER_PROF);
    }

    @Test void damagedSparPreferenceDoesNotBlockPlayerPresets() throws Exception {
        var store = new PlayerStore(dir);
        assertTrue(store.edit(A, d -> add(d, BOTS, bot("known", SOLDIER)) == 1));
        Path file = dir.resolve(A.toString()).resolve("presets.json");
        var root = store.require(A);
        root.addProperty(PlayerStore.LAST_SPAR, false);
        Files.writeString(file, root.toString());
        var fresh = new PlayerStore(dir);
        assertEquals("known", EntryFixtures.get(fresh.require(A), BOTS, 1).name());
        assertNull(BotSelection.Spar.read(fresh.read(A)));
        assertEquals(root, json(Files.readString(file)));
        root.add(PlayerStore.LAST_SPAR, json("{'bot':'custom:1','kit':[],'tier':0,'wins':2.5}"));
        assertEquals(new BotSelection.Spar("custom:1", null, 0, 1), BotSelection.Spar.read(root));
    }

    @Test void worldSlotsBlockOnlyTheReferencedTypeAndOwner() {
        var world = io.github.noncontextual.playerecho.world.WorldState.root();
        var root = new JsonObject();
        for (String key : List.of("strikeSettings", "panelPresets", SquadTemplates.KEY)) {
            var saved = world.get(key);
            try {
                var all = new JsonObject();
                all.add(A.toString(), json("{\"null\":{\"positions\":[{\"value\":{\"bot\":\"custom:17\"}}]}}"));
                world.add(key, all);
                assertTrue(usage(A, root, BOTS, 17).placed(), key);
                assertFalse(usage(B, root, BOTS, 17).any());
                assertFalse(kitInUse(A, root, 17));
            } finally {
                if (saved == null) world.remove(key);
                else world.add(key, saved);
            }
        }
    }

    @Test void customNamingAndSignedSkinUseTheirOwnTablesEvenAtTheSameNumber() {
        var root = new JsonObject();
        assertEquals(1, add(root, RULES, json("{\"name\":\"A\",\"rule\":{\"gen\":\"letters\"}}")));
        assertEquals(1, add(root, SKINS, json("{\"name\":\"A\",\"signed\":{\"value\":\"test\",\"signature\":\"sig\"}}")));
        var entries = new Players.Entries(root);
        var bot = new BotEntries.Bot("test", null, "custom:1", new JsonPrimitive(SOLDIER),
                new JsonPrimitive("custom:1"), SOLDIER, SOLDIER_PROF);
        var player = BotEntries.toPlayer(bot);
        assertTrue(entries.letters(player));
        assertFalse(entries.letters(player.select(SOLDIER, "Named", null, null, null, null, 0)));
        assertEquals("sig", entries.skin(bot.previewSkin()).signed().signature());
        assertNull(Players.Entries.NONE.skin(bot.previewSkin()));
    }

    @Test void derivedPlanKeepsInheritedChangesAndLeavesSharedPlanAlone() {
        var root = new JsonObject();
        var shared = json("{\"junk.pieces\":2,\"junk.enabled\":true}");
        assertEquals(1, add(root, PLANS, json("{\"name\":\"shared\",\"base\":\"preset:none\",\"changes\":" + shared + "}")));
        assertEquals(2, add(root, PLANS, json("{\"name\":\"child\",\"base\":\"custom:1\",\"changes\":{\"junk.enabled\":false}}")));
        root.add(io.github.noncontextual.playerecho.kits.KitRandom.KEY, json("{\"a\":\"custom:2\",\"b\":\"custom:1\"}"));
        assertEquals(json("{\"junk.pieces\":2,\"junk.enabled\":false}"), io.github.noncontextual.playerecho.kits.KitRandom.changes(root, "a"));
        assertEquals(shared, io.github.noncontextual.playerecho.kits.KitRandom.changes(root, "b"));
    }

    @Test
    void sharedKitDoesNotLinkTwoBotsOrElideEqualReferences() {
        var doc = new JsonObject();
        assertEquals(1, add(doc, BOTS, bot("same", SOLDIER)));
        assertEquals(2, add(doc, BOTS, bot("same", "preset:troop:null_general.spoke")));
        assertTrue(EntryStore.set(doc, BOTS, 2, bot("new", "preset:troop:null_wraith")));
        assertEquals(bot("same", SOLDIER), EntryFixtures.get(doc, BOTS, 1));
        assertEquals(bot("new", "preset:troop:null_wraith"), EntryFixtures.get(doc, BOTS, 2));
        var row = raw(doc, BOTS, 1);
        assertEquals(6, row.size() - 1);
        assertEquals(SOLDIER, row.get("style").getAsString());
        assertEquals(SOLDIER_PROF, row.get("proficiency").getAsString());
        assertFalse(EntryStore.set(doc, BOTS, 1, bot("wrong", "preset:mctiers:mace.standard")));
    }

    private static JsonObject definitions() {
        return json("""
                {"kits":[{"no":7,"name":"extra","items":[],"ender":[]}],"kitRandom":{"custom:7":"custom:1"},
                 "kitPlans":{"format":1,"nextNo":2,"rows":[{"no":1,"name":"random","base":"preset:none","changes":{"junk.enabled":true}}]},
                 "styles":{"format":1,"nextNo":12,"rows":[{"no":1,"name":"child","base":"custom:4"},
                    {"no":4,"name":"base","base":"preset:troop:law_lawman","prefs":{"engage.critTiming":1.5}}]},
                 "proficiencies":{"format":1,"nextNo":2,"rows":[{"no":1,"name":"trained","all":1,"skills":{"aim":-1},"base":2}]},
                 "bots":{"format":1,"nextNo":2,"rows":[{"no":1,"name":"unit","naming":"preset:alnum","style":"custom:1","proficiency":"custom:1",
                    "kit":{"start":"main","symbols":{"main":[
                      {"w":2,"seq":[{"kit":"preset:troop:law_lawman.lettuce"}]}, {"w":0,"seq":[{"kit":"custom:7"}]},
                      {"w":3,"seq":[{"kit":"preset:troop:law_lawman.lettuce"}]}]}},
                    "skin":"preset:null"}]}}
                """);
    }

    @Test
    void packsKeepZeroWeightDuplicatesBaseChainBindingsAndCorrections() {
        var source = definitions();
        assertEquals(1, usage(null, source, KITS, 7).bots());
        JsonObject pack = packs.export(source, BOTS, "custom:1");
        assertEquals(6, pack.getAsJsonArray("entries").size());
        assertFalse(pack.toString().contains("custom:"));
        assertFalse(pack.toString().contains("\"no\""));
        assertFalse(pack.toString().contains("\"icon\""));
        JsonObject target = new JsonObject();
        assertEquals(1, add(target, BOTS, bot("mine", SOLDIER)));
        assertEquals("custom:2", packs.install(target, json(pack.toString())));
        var unit = EntryFixtures.get(target, BOTS, 2);
        assertEquals("preset:null", unit.previewSkin());
        assertEquals(EntryFixtures.get(source, BOTS, 1).skin(), unit.skin());
        assertEquals(List.of(new io.github.noncontextual.playerecho.kits.PresetDefs.Candidate("preset:troop:law_lawman.lettuce", 2), new io.github.noncontextual.playerecho.kits.PresetDefs.Candidate("custom:1", 0),
                new io.github.noncontextual.playerecho.kits.PresetDefs.Candidate("preset:troop:law_lawman.lettuce", 3)), io.github.noncontextual.playerecho.kits.PresetDefs.candidates("kit", unit.kit()));
        assertEquals(EntryFixtures.get(source, PROFICIENCIES, 1), EntryFixtures.get(target, PROFICIENCIES, 1));
        assertEquals("custom:2", unit.styleRef().id());
        assertEquals("custom:1", EntryFixtures.get(target, STYLES, 2).base());
        assertEquals("preset:troop:law_lawman", EntryFixtures.get(target, STYLES, 1).base());
        assertEquals(1, EntryFixtures.delete(target, KITS, 1));
        assertTrue(raw(target, KITS, 1).has("ender"));
        assertTrue(target.getAsJsonObject("kitRandom").get("custom:1").isJsonPrimitive());
        assertEquals(json("{\"junk.enabled\":true}"), io.github.noncontextual.playerecho.kits.KitRandom.changes(target, "custom:1"));
        assertEquals(pack, packs.export(target, BOTS, "custom:2"));
        assertEquals("custom:3", packs.install(target, pack));
        assertEquals(bot("mine", SOLDIER), EntryFixtures.get(target, BOTS, 1));
    }

    @Test
    void differentOwnersAndSourceNumbersDoNotCollide() {
        var store = new PlayerStore(dir);
        assertTrue(store.edit(A, d -> add(d, BOTS, bot("A", SOLDIER)) == 1));
        assertTrue(store.edit(B, d -> add(d, BOTS, bot("B", SOLDIER)) == 1));
        assertTrue(store.edit(A, d -> add(d, BOTS, bot("second", SOLDIER)) == 2));
        var fresh = new PlayerStore(dir);
        assertEquals("A", EntryFixtures.get(fresh.read(A), BOTS, 1).name());
        assertEquals("B", EntryFixtures.get(fresh.read(B), BOTS, 1).name());
        assertNotNull(EntryFixtures.get(fresh.read(A), BOTS, 2));
        assertNull(EntryFixtures.get(fresh.read(B), BOTS, 2));
        assertTrue(fresh.read(null).isEmpty());
        assertFalse(fresh.edit(null, d -> true));
    }

    @Test
    void invalidRequiredEdgesAndCyclesRejectTheWholePack() {
        var source = definitions();
        JsonObject target = new JsonObject();
        add(target, BOTS, bot("local", SOLDIER));
        var before = target.deepCopy();
        for (String bad : List.of("custom:1", "local:missing", "local:e1", "local:e3", "preset:not-found")) {
            var pack = packs.export(source, BOTS, "custom:1");
            var style = pack.getAsJsonArray("entries").asList().stream().map(com.google.gson.JsonElement::getAsJsonObject)
                    .filter(row -> row.get("type").getAsString().equals("style")).reduce((a, b) -> b).orElseThrow();
            style.getAsJsonObject("playerecho:").addProperty("base", bad);
            assertThrows(IllegalArgumentException.class, () -> packs.install(target, pack));
            assertEquals(before, target);
        }
        var pack = packs.export(source, BOTS, "custom:1");
        pack.getAsJsonArray("entries").get(1).getAsJsonObject().addProperty("format", 99);
        assertThrows(IllegalArgumentException.class, () -> packs.install(target, pack));
        assertEquals(before, target);
    }

    @Test
    void brokenPersonalRowsStayInactiveWhenAnotherEntryGetsANumber() {
        var root = new JsonObject();
        add(root, BOTS, bot("broken", SOLDIER));
        add(root, BOTS, bot("healthy", SOLDIER));
        raw(root, BOTS, 1).addProperty("style", "custom:1");
        var before = raw(root, BOTS, 1).deepCopy();
        assertEquals(2, add(root, STYLES, STYLES.decode().apply(json("""
                {"name":"independent","base":"preset:troop:null_soldier.spoke"}
                """))));
        assertNull(EntryFixtures.get(root, BOTS, 1));
        assertEquals(before, raw(root, BOTS, 1));
        assertEquals("healthy", list(root, BOTS).getFirst().value().name());
        assertThrows(IllegalArgumentException.class, () -> packs.export(root, BOTS, "custom:1"));
    }

    @Test
    void invalidSkinKitAndRuntimeDataCannotEnterAPersonalTable() {
        var root = new JsonObject();
        for (String row : List.of(
                "\"type\":\"skin\",\"signed\":{\"value\":\"invalid\",\"signature\":\"invalid\"}",
                "\"type\":\"kit\",\"items\":{\"unknown_slot\":{}}",
                "\"type\":\"kit\",\"items\":[],\"owner\":\"runtime\"",
                "\"type\":\"style\",\"base\":\"local:m\"",
                "\"type\":\"proficiency\",\"base\":1,\"skills\":{\"aim\":0.5}")) {
            var pack = json("{\"format\":1,\"root\":\"local:m\",\"entries\":[{\"format\":1,\"id\":\"local:m\",\"name\":\"bad\"," + row + "}]}");
            assertThrows(IllegalArgumentException.class, () -> packs.install(root, pack));
            assertTrue(root.isEmpty());
        }
    }

    @Test
    void kitPlanBasesTravelWithTheirBindingAndBlockDeletion() {
        var pack = json("""
                {"format":1,"root":"local:k","entries":[
                {"format":1,"type":"kit","id":"local:k","name":"k","items":{},"random":"local:p"},
                {"format":1,"type":"kitPlan","id":"local:p","name":"p","base":"local:b","changes":{"junk.pieces":2}},
                {"format":1,"type":"kitPlan","id":"local:b","name":"b","base":"preset:none","changes":{"junk.enabled":true}}]}
                """);
        var first = new JsonObject();
        packs.install(first, pack);
        var second = new JsonObject();
        packs.install(second, packs.export(first, KITS, "custom:1"));
        assertEquals(1, EntryFixtures.delete(second, PLANS, 1));
        assertEquals(1, EntryFixtures.delete(second, PLANS, 2));
        assertEquals(json("""
                {"junk.enabled":true,"junk.pieces":2}
                """), io.github.noncontextual.playerecho.kits.KitRandom.changes(second, "custom:1"));
    }

    @Test
    void failedWriteAndUnknownVersionsLeaveFileViewAndCountersIntact() throws Exception {
        var store = new PlayerStore(dir);
        assertTrue(store.edit(A, d -> add(d, BOTS, bot("known", SOLDIER)) == 1));
        var file = dir.resolve(A.toString()).resolve("presets.json");
        var previous = Files.readString(file);
        var backup = Files.createDirectory(file.resolveSibling("presets.json.bak"));
        Files.writeString(backup.resolve("block"), "busy");
        assertFalse(store.edit(A, d -> add(d, BOTS, bot("unwritten", SOLDIER)) == 2));
        assertEquals(previous, Files.readString(file));
        assertEquals(json(previous), store.read(A));
        assertEquals(2, store.read(A).getAsJsonObject("bots").get("nextNo").getAsInt());
        var unknown = Files.createDirectories(dir.resolve(B.toString())).resolve("presets.json");
        Files.writeString(unknown, "{\"format\":87}");
        assertFalse(store.edit(B, d -> true));
        assertEquals("{\"format\":87}", Files.readString(unknown));
    }
}
