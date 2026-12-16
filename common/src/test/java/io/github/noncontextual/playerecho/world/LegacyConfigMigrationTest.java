package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LegacyConfigMigrationTest {
    @TempDir Path dir;

    private static final UUID OWNER = UUID.fromString("6646a4e0-5373-4ce6-aa4b-a7afbc82d660");

    @Test void incompleteSharedProfilesRemainWritableAndKeepFlatPreferences() throws Exception {
        for (String tail : new String[]{"", ",\"settings\":null", ",\"settings\":[]", ",\"settings\":false"}) {
            Path folder = Files.createTempDirectory(dir, "legacy");
            Path shared = folder.resolve("config-scope.json");
            String original = "{\"format\":1,\"shared\":true,\"ux\":{\"repertoire\":\"full\"}" + tail + "}";
            Files.writeString(shared, original);
            assertTrue(LegacyConfigMigration.migrateAll(folder, shared, null, null, OWNER).sharedMigrated());
            var live = WorldState.read(folder);
            var scope = new ConfigurationScope(shared, live);
            assertTrue(scope.shared());
            assertEquals("full", live.getAsJsonObject("ux").get("repertoire").getAsString());
            live.getAsJsonObject("ux").addProperty("repertoire", "canon");
            scope.persist(live, folder.resolve(WorldState.FILE));
            var again = WorldState.read(folder);
            new ConfigurationScope(shared, again);
            assertEquals("canon", again.getAsJsonObject("ux").get("repertoire").getAsString());
            assertFalse(LegacyConfigMigration.migrateAll(folder, shared, null, null, OWNER).changed());
            assertEquals(original, Files.readString(folder.resolve("config-scope.json.legacy.bak")));
        }
    }

    @Test void manualMigrationUpgradesCannonPresetsAndKitsWithoutAutoMutatingOnRead() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("world"));
        Path shared = dir.resolve("config-scope.json");
        Path playersDir = dir.resolve("players");
        String legacyShared = """
                {
                  "format": 1,
                  "shared": true,
                  "settings": {
                    "unitCap": 700,
                    "hostileTeams": null,
                    "kits": [
                      {"no": 1, "name": "spearmaster", "kitClass": "mace", "items": []},
                      {"no": 2, "name": "custom_kit_2", "kitClass": "sword", "items": []}
                    ],
                    "kitNextNo": 3,
                    "kitOverrides": {
                      "tier:mace": {"items": []},
                      "person:Wemmbu": {"items": []}
                    },
                    "panelPresets": {
                      "6646a4e0-5373-4ce6-aa4b-a7afbc82d660": {
                        "null": {
                          "cannon": {
                            "1": {"pattern": "hemisphere", "counts": {"disc": 1400, "hemisphere": 1296, "multiround": 6250}, "kind": "CROSSHAIR"}
                          }
                        }
                      }
                    }
                  }
                }
                """;
        Files.writeString(shared, legacyShared);

        // 未手动点迁移前，正常读档不会擅自改写旧文件
        assertThrows(IOException.class, () -> new ConfigurationScope(shared, new JsonObject()));
        assertEquals(legacyShared, Files.readString(shared));

        // 预先在 PlayerStore 放一个新版已有的同名 kit 和覆盖项，验证迁移不覆盖新版
        PlayerStore store = new PlayerStore(playersDir);
        assertTrue(store.edit(OWNER, doc -> {
            var arr = new com.google.gson.JsonArray();
            var existing = new JsonObject();
            existing.addProperty("no", 1);
            existing.addProperty("name", "spearmaster");
            existing.addProperty("kitClass", "new_mace");
            arr.add(existing);
            doc.add("kits", arr);
            doc.addProperty("kitNextNo", 2);
            var ov = new JsonObject();
            var keep = new JsonObject();
            keep.addProperty("keepNew", true);
            ov.add("tier:mace", keep);
            doc.add("kitOverrides", ov);
            return true;
        }));

        // 手动触发迁移
        var report = LegacyConfigMigration.migrateAll(worldDir, shared, playersDir, store, OWNER);
        assertTrue(report.sharedMigrated());
        assertEquals(1, report.playersUpdated());
        assertTrue(Files.exists(dir.resolve("config-scope.json.legacy.bak")), "应保留原文件备份");

        // 迁移后可正常被 ConfigurationScope 加载，凋零炮预设完整保留
        JsonObject world = WorldState.read(worldDir);
        ConfigurationScope scope = new ConfigurationScope(shared, world);
        assertTrue(scope.shared());
        assertEquals(700, world.get("unitCap").getAsInt());

        JsonObject cannonJson = world.getAsJsonObject("panelPresets")
                .getAsJsonObject(OWNER.toString())
                .getAsJsonObject("null")
                .getAsJsonObject("cannon")
                .getAsJsonObject("1");
        WitherCannonPattern.Settings cannon = new WitherCannonPattern.Settings();
        StrikeStore.readCannon(cannonJson, cannon);
        assertEquals(WitherCannonPattern.Pattern.HEMISPHERE, cannon.pattern);
        assertEquals(1296, cannon.count(WitherCannonPattern.Pattern.HEMISPHERE));
        assertEquals(1400, cannon.count(WitherCannonPattern.Pattern.DISC));

        // 校验旧 kit 和 kitOverrides 合并进 PlayerStore，且不覆盖新版已有项
        JsonObject playerDoc = store.read(OWNER);
        assertEquals(2, playerDoc.getAsJsonArray("kits").size(), "应保留原有 spearmaster 并补迁 custom_kit_2");
        assertEquals("new_mace", playerDoc.getAsJsonArray("kits").get(0).getAsJsonObject().get("kitClass").getAsString());
        assertEquals("custom_kit_2", playerDoc.getAsJsonArray("kits").get(1).getAsJsonObject().get("name").getAsString());
        assertEquals(3, playerDoc.get("kitNextNo").getAsInt());
        assertTrue(playerDoc.getAsJsonObject("kitOverrides").getAsJsonObject("tier:mace").get("keepNew").getAsBoolean());
        assertTrue(playerDoc.getAsJsonObject("kitOverrides").has("person:Wemmbu"));

        // 再次点击迁移应完全幂等（无变更）
        var repeat = LegacyConfigMigration.migrateAll(worldDir, shared, playersDir, store, OWNER);
        assertFalse(repeat.changed());
    }

    @Test void manualMigrationUpgradesFakeSoldiersSaveWithBackup() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("old_save"));
        Files.writeString(worldDir.resolve("fakesoldiers.json"), "{\"unitCap\":321,\"deathSound\":true}");

        var report = LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), dir.resolve("players2"), null, null);
        assertTrue(report.worldMigrated());
        JsonObject doc = WorldState.read(worldDir);
        assertEquals(SaveSchema.VERSION, doc.get(SaveSchema.VERSION_KEY).getAsString());
        assertEquals(321, doc.get("unitCap").getAsInt());
        assertTrue(Files.exists(worldDir.resolve("playerecho.json")));
        assertTrue(Files.exists(worldDir.resolve("fakesoldiers.json.bak")));
    }
}
