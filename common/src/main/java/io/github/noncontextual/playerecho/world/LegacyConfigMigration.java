package io.github.noncontextual.playerecho.world;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 自动迁移旧版本配置与存档（0.8.x / 0.9.7 / 0.9.8 → 0.9.9 schemaVersion/format "1.0.0"）：
 * 1. 旧存档 fakesoldiers.json → playerecho.json（原文件留 .bak 备份）；
 * 2. 旧版整型版本（format: 1 / schemaVersion: 1）或无版本但含已知旧配置键的文档自动升级到 "1.0.0"，写前留 .legacy.bak 备份；
 * 3. 旧版存于 config-scope.json / playerecho.json 的个人套件键（kits / kitOverrides / kitNextNo / kitRandom / kitCells）
 *    自动安全合并迁移进 config/playerecho/players/<uuid>/presets.json（不覆盖新版已有同名/同键项，幂等）。
 * 4. 技能参数（凋零炮 panelPresets.cannon、strikeSettings.cannon/tnt、gatePresets、hornSettings、ux 等）原样保留并校验类型。
 */
public final class LegacyConfigMigration {
    static final String LEGACY_WORLD_FILE = "fakesoldiers.json";
    private static final Set<String> LEGACY_ROOT_HINTS = Set.of(
            "settings", "kits", "kitOverrides", "kitNextNo", "kitRandom", "kitCells",
            "strikeSettings", "panelPresets", "gatePresets", "hornSettings", "ux", "unitCap", "leaderOrders", "devSettings"
    );
    private static final Set<String> PLAYER_KIT_KEYS = Set.of(
            "kits", "kitOverrides", "kitNextNo", "kitRandom", "kitCells"
    );
    private static final Pattern UUID_HEX = Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Gson SHARED_GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();

    public record Report(boolean worldMigrated, boolean sharedMigrated, int playersUpdated) {
        public boolean changed() {
            return worldMigrated || sharedMigrated || playersUpdated > 0;
        }

        public String summary() {
            StringBuilder sb = new StringBuilder("已迁移旧配置：");
            boolean first = true;
            if (worldMigrated) { sb.append("存档配置"); first = false; }
            if (sharedMigrated) { if (!first) sb.append("、"); sb.append("共享配置与炮/轰炸预设"); first = false; }
            if (playersUpdated > 0) { if (!first) sb.append("、"); sb.append(playersUpdated).append(" 名玩家的 kit/覆盖"); }
            sb.append("（已留备份并立即生效）");
            return sb.toString();
        }
    }

    /** 手动执行一次完整旧版配置迁移（仅迁移明确识别为旧版的文件，原件留备份，重复执行幂等）。 */
    public static Report migrateAll(Path worldDir, Path sharedPath, Path playersDir, PlayerStore store, UUID actor) throws IOException {
        boolean worldMigrated = false;
        boolean sharedMigrated = false;
        JsonObject worldDoc = null;
        JsonObject sharedDoc = null;
        JsonObject legacyWorldKits = new JsonObject();
        JsonObject legacySharedKits = new JsonObject();

        // 1. 存档目录 fakesoldiers.json 或旧版 playerecho.json
        if (worldDir != null) {
            Path cur = worldDir.resolve(WorldState.FILE);
            Path old = worldDir.resolve(LEGACY_WORLD_FILE);
            boolean fromOld = Files.notExists(cur) && Files.exists(old);
            Path src = fromOld ? old : (Files.exists(cur) ? cur : null);
            if (src != null) {
                worldDoc = GSON.fromJson(Files.readString(src, StandardCharsets.UTF_8), JsonObject.class);
                if (fromOld || isLegacy(worldDoc, SaveSchema.VERSION_KEY)) {
                    if (worldDoc == null) worldDoc = new JsonObject();
                    backupOnce(src, fromOld ? ".bak" : ".legacy.bak");
                    legacyWorldKits = upgradeWorld(worldDoc);
                    JsonFiles.writeAtomic(cur, GSON.toJson(worldDoc));
                    worldMigrated = true;
                    ModLog.LOG.info("{} 已迁移至 {} ({})", src, WorldState.FILE, SaveSchema.VERSION);
                }
            }
        }

        // 2. 共享配置 config-scope.json（含凋零炮 / TNT / 门预设与旧版 kits）
        if (sharedPath != null && Files.exists(sharedPath)) {
            sharedDoc = SHARED_GSON.fromJson(Files.readString(sharedPath, StandardCharsets.UTF_8), JsonObject.class);
            if (isLegacy(sharedDoc, "format") || incompleteUpgrade(sharedPath, sharedDoc)) {
                backupOnce(sharedPath, ".legacy.bak");
                legacySharedKits = upgradeShared(sharedDoc);
                Files.createDirectories(sharedPath.toAbsolutePath().getParent());
                JsonFiles.writeAtomic(sharedPath, SHARED_GSON.toJson(sharedDoc));
                sharedMigrated = true;
                ModLog.LOG.info("{} 已迁移至 format {}", sharedPath, SaveSchema.VERSION);
            }
        }

        // 3. 合并旧 kits / kitOverrides 等进 PlayerStore
        int playersUpdated = 0;
        if (store != null && (!legacySharedKits.isEmpty() || !legacyWorldKits.isEmpty())) {
            Set<UUID> owners = discoverPlayers(playersDir, worldDoc, sharedDoc);
            if (actor != null) owners.add(actor);
            Set<UUID> touched = new LinkedHashSet<>();
            final JsonObject sharedKits = legacySharedKits;
            final JsonObject worldKits = legacyWorldKits;
            for (UUID owner : owners) {
                boolean changed = false;
                if (!sharedKits.isEmpty() && store.edit(owner, target -> mergeIntoPlayer(target, sharedKits))) changed = true;
                if (!worldKits.isEmpty() && store.edit(owner, target -> mergeIntoPlayer(target, worldKits))) changed = true;
                if (changed) touched.add(owner);
            }
            playersUpdated = touched.size();
        }

        return new Report(worldMigrated, sharedMigrated, playersUpdated);
    }

    private LegacyConfigMigration() {}

    /** 仅识别明确的旧版文档（版本为整型 1，或缺失版本但带有已知旧配置键）；空文档或未知/未来版本仍交由 SaveSchema.requireVersion 拒绝。 */
    public static boolean isLegacy(JsonObject doc, String versionKey) {
        if (doc == null) return false;
        JsonElement ver = doc.get(versionKey);
        if (new JsonPrimitive(SaveSchema.VERSION).equals(ver)) return false;
        if (ver instanceof JsonPrimitive p && p.isNumber()) {
            String raw = p.getAsString();
            return "1".equals(raw);
        }
        if (ver != null) return false;
        for (String hint : LEGACY_ROOT_HINTS) {
            if (doc.has(hint)) return true;
        }
        return false;
    }

    // rc.1 could update only the version. Repair only an exact match for that transformation.
    private static boolean incompleteUpgrade(Path shared, JsonObject doc) throws IOException {
        if (doc == null || !new JsonPrimitive(SaveSchema.VERSION).equals(doc.get("format"))
                || doc.get("settings") instanceof JsonObject) return false;
        Path backup = shared.resolveSibling(shared.getFileName() + ".legacy.bak");
        if (!Files.isRegularFile(backup)) return false;
        JsonObject old = SHARED_GSON.fromJson(Files.readString(backup), JsonObject.class);
        if (!isLegacy(old, "format")) return false;
        old.addProperty("format", SaveSchema.VERSION);
        return old.equals(doc);
    }

    /** 迁前备份一次，已存在同名备份时不覆盖最初原件。 */
    static void backupOnce(Path source, String suffix) throws IOException {
        if (source == null || Files.notExists(source)) return;
        Path backup = source.resolveSibling(source.getFileName().toString() + suffix);
        if (Files.notExists(backup)) {
            Files.copy(source, backup, StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    /** 升级旧版 playerecho.json / fakesoldiers.json 到 1.0.0，并提取需迁入 PlayerStore 的旧个人套件键。 */
    public static JsonObject upgradeWorld(JsonObject doc) {
        doc.addProperty(SaveSchema.VERSION_KEY, SaveSchema.VERSION);
        doc.remove("leaderClick");
        doc.remove("hostileTeams");
        return extractLegacyPlayerKeys(doc);
    }

    /** 升级旧版 config-scope.json（如 format: 1）到 1.0.0，清理 settings 中已迁走或废弃的键，返回提取出的旧个人套件键。 */
    public static JsonObject upgradeShared(JsonObject doc) {
        doc.addProperty("format", SaveSchema.VERSION);
        if (doc.has("shared") && !SaveSchema.fits(SaveSchema.Shape.BOOLEAN, doc.get("shared"))) doc.remove("shared");
        JsonObject settings = doc.get("settings") instanceof JsonObject s ? s : new JsonObject();
        doc.add("settings", settings);
        var shapes = SaveSchema.shareableShapes();
        for (String key : shapes.keySet()) {
            if (!settings.has(key) && doc.has(key)) settings.add(key, doc.remove(key));
        }
        for (String key : PLAYER_KIT_KEYS) {
            if (!settings.has(key) && doc.has(key)) settings.add(key, doc.remove(key));
        }
        settings.remove("hostileTeams");
        settings.remove("leaderClick");
        JsonObject extracted = extractLegacyPlayerKeys(settings);
        settings.entrySet().removeIf(e -> {
            var shape = shapes.get(e.getKey());
            return e.getValue().isJsonNull() ? shape == null : shape != null && !SaveSchema.fits(shape, e.getValue());
        });
        if (settings.get("atmosphere") instanceof JsonObject sky && sky.has("active")
                && !SaveSchema.fits(SaveSchema.Shape.BOOLEAN, sky.get("active"))) sky.remove("active");
        return extracted;
    }

    /** 从旧文档中摘出 kits / kitOverrides / kitNextNo / kitRandom / kitCells 并从源对象移除。 */
    static JsonObject extractLegacyPlayerKeys(JsonObject source) {
        JsonObject out = new JsonObject();
        if (source == null) return out;
        for (String key : PLAYER_KIT_KEYS) {
            if (source.has(key) && !source.get(key).isJsonNull()) {
                out.add(key, source.remove(key));
            } else {
                source.remove(key);
            }
        }
        return out;
    }

    /** 收集所有应接收旧个人套件迁移的玩家 UUID（来自 players/ 目录、strikeSettings、panelPresets、gatePresets、hornSettings）。 */
    static Set<UUID> discoverPlayers(Path playersDir, JsonObject... docs) {
        Set<UUID> ids = new LinkedHashSet<>();
        if (playersDir != null && Files.isDirectory(playersDir)) {
            try (var stream = Files.list(playersDir)) {
                stream.filter(Files::isDirectory).forEach(p -> parseUuid(p.getFileName().toString(), ids));
            } catch (IOException e) {
                ModLog.dataFailure(playersDir.toString(), e);
            }
        }
        for (JsonObject doc : docs) {
            if (doc == null) continue;
            collectUuidsFrom(doc, ids);
            if (doc.get("settings") instanceof JsonObject s) collectUuidsFrom(s, ids);
        }
        return ids;
    }

    private static void collectUuidsFrom(JsonObject obj, Set<UUID> ids) {
        for (String section : new String[]{"strikeSettings", "panelPresets", "gatePresets", "hornSettings", "strikeSlots"}) {
            if (obj.get(section) instanceof JsonObject map) {
                for (String key : map.keySet()) parseUuid(key, ids);
            }
        }
    }

    private static void parseUuid(String raw, Set<UUID> ids) {
        if (raw == null || !UUID_HEX.matcher(raw).matches()) return;
        ids.add(UUID.fromString(raw));
    }

    /** 将提取出的旧个人套件安全合并进指定玩家的 PlayerStore（已有同名 kit 或同键 override 保留新版，不覆盖）。 */
    public static int migratePlayerKits(PlayerStore store, Set<UUID> owners, JsonObject legacy) {
        if (store == null || owners == null || owners.isEmpty() || legacy == null || legacy.isEmpty()) return 0;
        int migrated = 0;
        for (UUID owner : owners) {
            boolean ok = store.edit(owner, target -> mergeIntoPlayer(target, legacy));
            if (ok) migrated++;
        }
        return migrated;
    }

    static boolean mergeIntoPlayer(JsonObject target, JsonObject legacy) {
        boolean changed = false;
        // 1. kits（数组，按 name 去重，编号冲突自动顺延）
        if (legacy.get("kits") instanceof JsonArray oldKits && !oldKits.isEmpty()) {
            JsonArray curKits = target.get("kits") instanceof JsonArray a ? a : new JsonArray();
            Set<String> names = new LinkedHashSet<>();
            Set<Integer> usedNos = new LinkedHashSet<>();
            int maxNo = target.get("kitNextNo") instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() - 1 : 0;
            for (JsonElement el : curKits) {
                if (el instanceof JsonObject k) {
                    if (k.get("name") instanceof JsonPrimitive n && n.isString()) names.add(n.getAsString());
                    if (k.get("no") instanceof JsonPrimitive no && no.isNumber()) {
                        int v = no.getAsInt();
                        usedNos.add(v);
                        if (v > maxNo) maxNo = v;
                    }
                }
            }
            for (JsonElement el : oldKits) {
                if (!(el instanceof JsonObject oldKit)) continue;
                String name = oldKit.get("name") instanceof JsonPrimitive n && n.isString() ? n.getAsString() : null;
                if (name != null && names.contains(name)) continue;
                JsonObject copy = oldKit.deepCopy();
                int no = copy.get("no") instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() : 0;
                if (no < 1 || usedNos.contains(no)) {
                    no = maxNo + 1;
                    copy.addProperty("no", no);
                }
                usedNos.add(no);
                if (no > maxNo) maxNo = no;
                if (name != null) names.add(name);
                curKits.add(copy);
                changed = true;
            }
            if (changed) {
                target.add("kits", curKits);
                int nextNo = maxNo + 1;
                if (legacy.get("kitNextNo") instanceof JsonPrimitive p && p.isNumber()) {
                    nextNo = Math.max(nextNo, p.getAsInt());
                }
                int curNext = target.get("kitNextNo") instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() : 1;
                target.addProperty("kitNextNo", Math.max(curNext, nextNo));
            }
        }
        // 2. kitOverrides / kitRandom / kitCells（对象，按 key 补缺，不覆盖新版已有项）
        for (String key : new String[]{"kitOverrides", "kitRandom", "kitCells"}) {
            if (!(legacy.get(key) instanceof JsonObject oldMap) || oldMap.isEmpty()) continue;
            JsonObject curMap = target.get(key) instanceof JsonObject o ? o : new JsonObject();
            boolean mapChanged = false;
            for (var entry : oldMap.entrySet()) {
                if (!curMap.has(entry.getKey())) {
                    curMap.add(entry.getKey(), entry.getValue().deepCopy());
                    mapChanged = true;
                }
            }
            if (mapChanged) {
                target.add(key, curMap);
                changed = true;
            }
        }
        return changed;
    }
}
