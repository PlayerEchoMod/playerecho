package io.github.noncontextual.playerecho.boss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.boss.BuiltinDefaults.Item;
import io.github.noncontextual.playerecho.boss.BuiltinDefaults.Kind;
import io.github.noncontextual.playerecho.world.PlayerStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuiltinDefaultsTest {
    private static JsonObject saved() {
        return JsonParser.parseString("""
                {"kits":[{"no":3,"name":"mine"}],
                 "factionOverrides":{"templates":{"spokeishere":{"squads":[]},"own-template":{"squads":[]}},
                   "factions":{"null":{"remove":["a"]},"custom:00000000-0000-0000-0000-000000000001":{"remove":["b"]}}},
                 "kitOverrides":{"troop:a":{"items":[]},"dev_leader":{"items":[]}},
                 "kitCells":{"troop:b":{"0":{"chance":0.5}},"custom:3":{"0":{"chance":0.5}}},
                 "kitRandom":{"troop:a":"preset:none","custom:3":"preset:none"}}""").getAsJsonObject();
    }

    private static List<Item> changed(JsonObject root) {
        return BuiltinDefaults.changed(root, "spokeishere"::equals);
    }

    @Test
    void listsOnlyBuiltinContent() {
        assertEquals(List.of(new Item(Kind.SQUADS, "spokeishere"), new Item(Kind.TROOPS, "null"), new Item(Kind.KIT, "troop:a"), new Item(Kind.KIT, "troop:b")),
                changed(saved()));
        assertEquals(List.of(), changed(new JsonObject()));
    }

    @Test
    void oneItemLeavesTheRest() {
        var root = saved();
        BuiltinDefaults.clear(root, new Item(Kind.KIT, "troop:a"));
        var expected = saved();
        expected.getAsJsonObject("kitOverrides").remove("troop:a");
        expected.getAsJsonObject("kitRandom").remove("troop:a");
        assertEquals(expected, root);
    }

    @Test
    void allKeepsCustomContent() {
        var root = saved();
        changed(saved()).forEach(i -> BuiltinDefaults.clear(root, i));
        assertEquals(JsonParser.parseString("""
                {"kits":[{"no":3,"name":"mine"}],
                 "factionOverrides":{"templates":{"own-template":{"squads":[]}},
                   "factions":{"custom:00000000-0000-0000-0000-000000000001":{"remove":["b"]}}},
                 "kitOverrides":{"dev_leader":{"items":[]}},
                 "kitCells":{"custom:3":{"0":{"chance":0.5}}},
                 "kitRandom":{"custom:3":"preset:none"}}"""), root);
    }

    @Test
    void backupKeepsTheOldDocument(@TempDir Path dir) throws Exception {
        var store = new PlayerStore(dir);
        var owner = new UUID(0, 1);
        assertTrue(store.backup(owner));
        assertTrue(store.edit(owner, root -> { root.add("kitOverrides", new JsonObject()); return true; }));
        String before = Files.readString(dir.resolve(owner.toString()).resolve("presets.json"));
        assertTrue(store.backup(owner));
        assertTrue(store.edit(owner, root -> { root.remove("kitOverrides"); return true; }));
        try (var files = Files.list(dir.resolve(owner.toString()))) {
            var kept = files.filter(f -> f.getFileName().toString().matches("presets\\.json\\.\\d{8}-\\d{6}-\\d{3}\\.bak")).toList();
            assertEquals(1, kept.size());
            assertEquals(before, Files.readString(kept.getFirst()));
        }
    }
}
