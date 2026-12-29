package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.Position;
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
    private static final java.util.function.ToIntFunction<JsonObject> GEN = io.github.noncontextual.playerecho.migrate.LegacyGeneration::upgrade;

    @Test void incompleteSharedProfilesRemainWritableAndKeepFlatPreferences() throws Exception {
        for (String tail : new String[]{"", ",\"settings\":null", ",\"settings\":[]", ",\"settings\":false"}) {
            Path folder = Files.createTempDirectory(dir, "legacy");
            Path shared = folder.resolve("config-scope.json");
            String original = "{\"format\":1,\"shared\":true,\"ux\":{\"repertoire\":\"full\"}" + tail + "}";
            Files.writeString(shared, original);
            assertTrue(LegacyConfigMigration.migrateAll(folder, shared, null, null, OWNER, GEN).sharedMigrated());
            var live = WorldState.read(folder);
            var scope = new ConfigurationScope(shared, live);
            assertTrue(scope.shared());
            assertEquals("full", live.getAsJsonObject("ux").get("repertoire").getAsString());
            live.getAsJsonObject("ux").addProperty("repertoire", "canon");
            scope.persist(live, folder.resolve(WorldState.FILE));
            var again = WorldState.read(folder);
            new ConfigurationScope(shared, again);
            assertEquals("canon", again.getAsJsonObject("ux").get("repertoire").getAsString());
            assertFalse(LegacyConfigMigration.migrateAll(folder, shared, null, null, OWNER, GEN).changed());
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
                      "mctiers:mace.standard": {"items": []},
                      "person:Wemmbu.kingdoms": {"items": []}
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
            ov.add("mctiers:mace.standard", keep);
            doc.add("kitOverrides", ov);
            return true;
        }));

        // 手动触发迁移
        var report = LegacyConfigMigration.migrateAll(worldDir, shared, playersDir, store, OWNER, GEN);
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
        assertTrue(playerDoc.getAsJsonObject("kitOverrides").getAsJsonObject("mctiers:mace.standard").get("keepNew").getAsBoolean());
        assertTrue(playerDoc.getAsJsonObject("kitOverrides").has("person:Wemmbu.kingdoms"));

        // 再次点击迁移应完全幂等（无变更）
        var repeat = LegacyConfigMigration.migrateAll(worldDir, shared, playersDir, store, OWNER, GEN);
        assertFalse(repeat.changed());
    }

    @Test void manualMigrationUpgradesFakeSoldiersSaveWithBackup() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("old_save"));
        Files.writeString(worldDir.resolve("fakesoldiers.json"), "{\"unitCap\":321,\"deathSound\":true}");

        var report = LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), dir.resolve("players2"), null, null, GEN);
        assertTrue(report.worldMigrated());
        JsonObject doc = WorldState.read(worldDir);
        assertEquals(SaveSchema.VERSION, doc.get(SaveSchema.VERSION_KEY).getAsString());
        assertEquals(321, doc.get("unitCap").getAsInt());
        assertTrue(Files.exists(worldDir.resolve("playerecho.json")));
        assertTrue(Files.exists(worldDir.resolve("fakesoldiers.json.bak")));
    }

    private static String generation(String slots) {
        return "\"panelPresets\":{\"" + OWNER + "\":{\"null\":{\"generation\":{" + slots + "}}}}";
    }

    private static String oldSlot(int soldiers) {
        return "{\"soldiers\":" + soldiers + ",\"generals\":1,\"commanders\":0,\"wraith\":0,\"slicee\":false,\"underscore\":false}";
    }

    private static JsonObject slot(JsonObject doc, String n) {
        return doc.getAsJsonObject("panelPresets").getAsJsonObject(OWNER.toString()).getAsJsonObject("null")
                .getAsJsonObject("generation").getAsJsonObject(n);
    }

    private static int soldiers(JsonObject preset) {
        return Position.total(StrikeStore.fromJson(preset).positions, io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot);
    }

    @Test void oldSaveIsMergedWhenNewFileAlreadyExists() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("both"));
        String kept = "{\"id\":\"soldier\",\"bot\":\"" + io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot + "\",\"count\":2}";
        String current = "{\"schemaVersion\":\"1.0.0\",\"unitCap\":300," + generation(
                "\"1\":{\"positions\":[],\"botTemplates\":[]},\"2\":{\"positions\":[" + kept + "],\"botTemplates\":[]}") + "}";
        Files.writeString(worldDir.resolve("playerecho.json"), current);
        Files.writeString(worldDir.resolve("fakesoldiers.json"), "{\"unitCap\":321,\"deathSound\":true," + generation(
                "\"1\":" + oldSlot(3) + ",\"2\":" + oldSlot(5) + ",\"3\":" + oldSlot(4)) + "}");

        var report = LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), null, null, null, GEN);
        assertTrue(report.worldMigrated());
        assertEquals(2, report.conflictsKept(), "unitCap 与预设 2 的 positions 冲突，保留当前值");
        assertTrue(report.summary().contains("2 项"));
        JsonObject doc = WorldState.read(worldDir);
        assertEquals(3, soldiers(slot(doc, "1")), "空占位预设由旧预设替换");
        assertEquals(1, Position.total(StrikeStore.fromJson(slot(doc, "1")).positions, io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot));
        assertEquals(2, soldiers(slot(doc, "2")), "非空冲突保留当前");
        assertEquals(4, soldiers(slot(doc, "3")), "当前缺的预设从旧档导入");
        assertEquals(300, doc.get("unitCap").getAsInt());
        assertTrue(doc.get("deathSound").getAsBoolean());
        assertEquals(current, Files.readString(worldDir.resolve("playerecho.json.legacy.bak")));
        assertTrue(Files.exists(worldDir.resolve("fakesoldiers.json.bak")));
        assertTrue(Files.exists(worldDir.resolve("fakesoldiers.json.migrated")));

        String merged = Files.readString(worldDir.resolve("playerecho.json"));
        var repeat = LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), null, null, null, GEN);
        assertFalse(repeat.changed());
        assertEquals(merged, Files.readString(worldDir.resolve("playerecho.json")));
    }

    @Test void legacyPlayerEchoSaveUpgradesGenerationPresetsAndDrafts() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("v1"));
        Files.writeString(worldDir.resolve("playerecho.json"), "{\"schemaVersion\":1," + generation("\"1\":" + oldSlot(2))
                + ",\"strikeSettings\":{\"" + OWNER + "\":{\"kind\":\"SELF\",\"soldiers\":4,\"persons\":[\"template:squad_a\",\"no_such_person_x\"],"
                + "\"cannon\":{\"counts\":{\"disc\":10}}}},"
                + "\"strikeSlots\":{\"" + OWNER + "\":{\"1\":{\"settings\":{\"counts\":{\"high_lawman\":2}}}}},"
                + "\"demoBackup\":{\"" + OWNER + "\":{\"settings\":" + oldSlot(6) + "}}}");

        var report = LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), null, null, null, GEN);
        assertTrue(report.worldMigrated());
        assertEquals(1, report.skipped(), "认不出的人物计入跳过");
        assertTrue(report.summary().contains("1 个人物或 kit 认不出"));
        JsonObject doc = WorldState.read(worldDir);
        JsonObject slotSettings = doc.getAsJsonObject("strikeSlots").getAsJsonObject(OWNER.toString()).getAsJsonObject("1").getAsJsonObject("settings");
        assertEquals(2, Position.total(StrikeStore.fromJson(slotSettings).positions, io.github.noncontextual.playerecho.army.TroopFixture.of("law", "lawman").bot), "只有 counts 的旧编制按旧 LAW 别名转换");
        assertEquals(6, soldiers(doc.getAsJsonObject("demoBackup").getAsJsonObject(OWNER.toString()).getAsJsonObject("settings")));
        assertEquals(2, soldiers(slot(doc, "1")));
        JsonObject draft = doc.getAsJsonObject("strikeSettings").getAsJsonObject(OWNER.toString());
        assertEquals(4, soldiers(draft));
        assertEquals(java.util.List.of("squad_a"), StrikeStore.fromJson(draft).templates());
        assertFalse(draft.has("soldiers"));
        assertEquals(10, draft.getAsJsonObject("cannon").getAsJsonObject("counts").get("disc").getAsInt());
    }

    @Test void versionOnlyUpgradedSaveStillConvertsOldPresets() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("v100"));
        Files.writeString(worldDir.resolve("playerecho.json"), "{\"schemaVersion\":\"1.0.0\"," + generation("\"1\":" + oldSlot(4)
                + ",\"2\":{\"pattern\":\"disc\",\"counts\":{\"disc\":5}}") + "}");
        assertTrue(LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), null, null, null, GEN).worldMigrated());
        JsonObject doc = WorldState.read(worldDir);
        assertEquals(4, soldiers(slot(doc, "1")));
        assertFalse(slot(doc, "2").has("positions"), "凋零炮的 counts 不是编制");
        assertFalse(LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), null, null, null, GEN).changed());
    }

    @Test void oldDraftMergesIntoPlayerWhoOnlySavedAnotherArmy() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("armies"));
        String law = "{\"positions\":[{\"id\":\"lawman\",\"bot\":\"" + io.github.noncontextual.playerecho.army.TroopFixture.of("law", "lawman").bot + "\",\"count\":1}],\"botTemplates\":[]}";
        Files.writeString(worldDir.resolve("playerecho.json"), "{\"schemaVersion\":\"1.0.0\",\"strikeSettings\":{\"" + OWNER + "\":{\"armies\":{\"law\":" + law + "}}}}");
        Files.writeString(worldDir.resolve("fakesoldiers.json"), "{\"strikeSettings\":{\"" + OWNER + "\":{\"kind\":\"SELF\",\"soldiers\":3}}}");
        assertTrue(LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), null, null, null, GEN).worldMigrated());
        JsonObject draft = WorldState.read(worldDir).getAsJsonObject("strikeSettings").getAsJsonObject(OWNER.toString());
        assertEquals(3, soldiers(draft));
        assertTrue(draft.get("botTemplates").isJsonArray());
        assertEquals(1, Position.total(StrikeStore.fromJson(draft.getAsJsonObject("armies").get("law")).positions, io.github.noncontextual.playerecho.army.TroopFixture.of("law", "lawman").bot));
    }

    @Test void readsDraftMissingTemplates() {
        assertEquals(0, StrikeStore.fromJson(JsonParser.parseString("{\"positions\":[]}")).templates().size());
    }

    @Test void failedWriteLeavesOldFilePendingAndKeepsKits() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("retry"));
        Path playersDir = Files.createDirectory(dir.resolve("players-retry"));
        Files.writeString(worldDir.resolve("playerecho.json"), "{\"schemaVersion\":\"1.0.0\"}");
        Files.writeString(worldDir.resolve("fakesoldiers.json"), "{\"kits\":[{\"no\":1,\"name\":\"old_kit\",\"kitClass\":\"sword\",\"items\":[]}],"
                + generation("\"1\":" + oldSlot(2)) + "}");
        Path blocker = Files.writeString(playersDir.resolve(OWNER.toString()), "not a directory");
        assertThrows(IOException.class, () -> LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), playersDir,
                new PlayerStore(playersDir), OWNER, GEN));
        assertEquals("{\"schemaVersion\":\"1.0.0\"}", Files.readString(worldDir.resolve("playerecho.json")));
        assertFalse(Files.exists(worldDir.resolve("fakesoldiers.json.migrated")));

        Files.delete(blocker);
        PlayerStore store = new PlayerStore(playersDir);
        var report = LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), playersDir, store, OWNER, GEN);
        assertTrue(report.worldMigrated());
        assertEquals(1, report.playersUpdated());
        assertEquals("old_kit", store.read(OWNER).getAsJsonArray("kits").get(0).getAsJsonObject().get("name").getAsString());
        assertEquals(2, soldiers(slot(WorldState.read(worldDir), "1")));
    }

    @Test void unversionedSaveIsPendingOnceThenReadable() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("unversioned"));
        Path world = worldDir.resolve("playerecho.json"), shared = dir.resolve("no-scope.json");
        Files.writeString(world, "{\"leaderUiVersion\":2,\"leaderGateBlocks\":{},\"joinNotice\":{}}");
        assertTrue(LegacyConfigMigration.pending(world, shared));
        LegacyConfigMigration.migrateAll(worldDir, shared, null, null, null, GEN);
        assertFalse(LegacyConfigMigration.pending(world, shared));
        assertTrue(WorldState.read(worldDir).has("leaderGateBlocks"));
        assertTrue(Files.exists(worldDir.resolve("playerecho.json.legacy.bak")));
    }

    @Test void unsupportedCurrentVersionRefusesMerge() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("future"));
        String future = "{\"schemaVersion\":\"2.0.0\"}";
        Files.writeString(worldDir.resolve("playerecho.json"), future);
        Files.writeString(worldDir.resolve("fakesoldiers.json"), "{\"unitCap\":5}");
        assertThrows(IOException.class, () -> LegacyConfigMigration.migrateAll(worldDir, dir.resolve("missing-scope.json"), null, null, null, GEN));
        assertEquals(future, Files.readString(worldDir.resolve("playerecho.json")));
        assertFalse(Files.exists(worldDir.resolve("playerecho.json.legacy.bak")));
    }

    @Test void sharedKitsWinOverWorldKitsAndConflictIsCounted() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("kits"));
        Path playersDir = dir.resolve("players-kits");
        Path shared = dir.resolve("kits-scope.json");
        Files.writeString(shared, "{\"format\":1,\"settings\":{\"kits\":[{\"no\":1,\"name\":\"k1\",\"kitClass\":\"mace\",\"items\":[]}]}}");
        Files.writeString(worldDir.resolve("playerecho.json"), "{\"schemaVersion\":1,\"kits\":[{\"no\":1,\"name\":\"k1\",\"kitClass\":\"sword\",\"items\":[]}]}");
        PlayerStore store = new PlayerStore(playersDir);
        var report = LegacyConfigMigration.migrateAll(worldDir, shared, playersDir, store, OWNER, GEN);
        assertEquals(1, report.kitConflicts());
        assertEquals("mace", store.read(OWNER).getAsJsonArray("kits").get(0).getAsJsonObject().get("kitClass").getAsString());
    }

    @Test void sharedModeAlsoReceivesImportedPresets() throws Exception {
        Path worldDir = Files.createDirectory(dir.resolve("sharedmode"));
        Path shared = dir.resolve("shared-mode.json");
        Files.writeString(shared, "{\"format\":\"1.0.0\",\"shared\":true,\"settings\":{\"panelPresets\":{}}}");
        Files.writeString(worldDir.resolve("fakesoldiers.json"), "{" + generation("\"1\":" + oldSlot(3)) + "}");
        var report = LegacyConfigMigration.migrateAll(worldDir, shared, null, null, null, GEN);
        assertTrue(report.sharedMigrated());
        JsonObject live = WorldState.read(worldDir);
        new ConfigurationScope(shared, live);
        assertEquals(3, soldiers(slot(live, "1")), "热重载按共享配置覆盖后仍能看到迁入的预设");
    }
}
