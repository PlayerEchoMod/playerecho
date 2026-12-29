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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

/**
 * 旧版配置迁移：打开世界时存档或共享配置是旧版（pending）就自动跑一次，开发者面板「迁移旧版配置」可再手动跑（0.8.x / 0.9.7 / 0.9.8 → schemaVersion/format "1.0.0"）：
 * 1. 旧存档 fakesoldiers.json 升级后成为 playerecho.json；playerecho.json 已存在且没有 fakesoldiers.json.migrated 完成标记时升级后并入（mergeMissing）；
 * 2. 旧版整型版本（format: 1 / schemaVersion: 1）或无版本但含已知旧配置键的文档升级到 "1.0.0"；当前文件是未知版本时拒绝合并；
 * 3. 旧版存于 config-scope.json / playerecho.json 的个人套件键（kits / kitOverrides / kitNextNo / kitRandom / kitCells）
 *    合并进 config/playerecho/players/<uuid>/presets.json，先共享后存档，同名 / 同键先到者保留，冲突计数；
 * 4. GENERATION_ROOTS 下旧形状的编制不论版本号都经调用方给的 generation 换成现行 positions 形状；
 * 5. 先在内存里算好所有文档，再按玩家 → 共享 → 存档 → 完成标记依次写盘，写前各留一次备份；任一步失败即抛出，重跑从头再算。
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
    private static final List<String> GENERATION_ROOTS = List.of("panelPresets", "strikeSettings", "strikeSlots", "demoBackup");
    private static final String PRESETS = "panelPresets", DONE = ".migrated";

    /** 一次迁移里累计的计数 */
    static final class Tally {
        int kept, skipped;
        final Set<String> kitConflicts = new TreeSet<>();
    }

    public record Report(boolean worldMigrated, boolean sharedMigrated, int playersUpdated, int conflictsKept, int kitConflicts, int skipped) {
        public boolean changed() {
            return worldMigrated || sharedMigrated || playersUpdated > 0;
        }

        public String summary() {
            StringBuilder sb = new StringBuilder("已迁移旧配置：");
            List<String> parts = new ArrayList<>();
            if (worldMigrated) parts.add("存档配置");
            if (sharedMigrated) parts.add("共享配置与预设");
            if (playersUpdated > 0) parts.add(playersUpdated + " 名玩家的 kit/覆盖");
            sb.append(String.join("、", parts));
            if (conflictsKept > 0) sb.append("；").append(conflictsKept).append(" 项与当前设置冲突，保留当前值");
            if (kitConflicts > 0) sb.append("；").append(kitConflicts).append(" 个同名 kit / 覆盖项与已有的不同，保留已有的（共享配置优先于存档）");
            if (skipped > 0) sb.append("；旧编制里 ").append(skipped).append(" 个人物或 kit 认不出，已跳过（详见日志）");
            sb.append("（已留备份并重新加载）");
            return sb.toString();
        }
    }

    /** 存档或共享配置是不是旧版：是的话不迁移就读不了，整个存档不可写（开门、保存设置都会被拒） */
    static boolean pending(Path world, Path shared) throws IOException {
        return (Files.exists(world) ? isLegacy(readObject(world), SaveSchema.VERSION_KEY) : Files.exists(world.resolveSibling(LEGACY_WORLD_FILE)))
                || Files.exists(shared) && isLegacy(readObject(shared), "format");
    }

    /**
     * 执行一次完整旧版配置迁移。generation：旧形状编制原地升级，返回跳过的项数，不是旧形状返回 -1；
     * null = 读档时自动跑：编制留给随后的 Migration 按军队与时期换，已有 playerecho.json 时不并入更早的 fakesoldiers.json（玩家后来删掉的会回来）
     */
    public static Report migrateAll(Path worldDir, Path sharedPath, Path playersDir, PlayerStore store, UUID actor,
                                    ToIntFunction<JsonObject> generation) throws IOException {
        Tally tally = new Tally();
        JsonObject worldKits = new JsonObject(), oldKits = new JsonObject(), sharedKits = new JsonObject();

        // 1. 存档目录：全部先在内存里算
        Path cur = null, old = null;
        JsonObject worldDoc = null;
        boolean worldChanged = false, pendingOld = false;
        if (worldDir != null) {
            cur = worldDir.resolve(WorldState.FILE);
            old = worldDir.resolve(LEGACY_WORLD_FILE);
            boolean hasCur = Files.exists(cur);
            pendingOld = Files.exists(old) && (!hasCur || generation != null && Files.notExists(backupPath(old, DONE)));
            worldDoc = hasCur ? readObject(cur) : null;
            boolean supported = worldDoc != null && new JsonPrimitive(SaveSchema.VERSION).equals(worldDoc.get(SaveSchema.VERSION_KEY));
            if (hasCur && isLegacy(worldDoc, SaveSchema.VERSION_KEY)) {
                worldKits = upgradeWorld(worldDoc, generation, tally);
                worldChanged = true;
            } else if (hasCur && !supported) {
                if (pendingOld) throw new IOException(WorldState.FILE + " 的版本不受支持，未合并 " + LEGACY_WORLD_FILE);
                worldDoc = null;
            } else if (hasCur) {
                worldChanged = upgradeGenerations(worldDoc, generation, tally);
            }
            if (pendingOld) {
                JsonObject oldDoc = readObject(old);
                if (oldDoc == null) oldDoc = new JsonObject();
                oldKits = upgradeWorld(oldDoc, generation, tally);
                if (worldDoc == null) worldDoc = oldDoc;
                else tally.kept += mergeMissing(worldDoc, oldDoc);
                worldChanged = true;
            }
        }

        // 2. 共享配置 config-scope.json；共享模式下面板预设整键取自共享配置，迁进存档的预设也要并进去才看得见
        JsonObject sharedDoc = null;
        boolean sharedChanged = false;
        if (sharedPath != null && Files.exists(sharedPath)) {
            sharedDoc = SHARED_GSON.fromJson(Files.readString(sharedPath, StandardCharsets.UTF_8), JsonObject.class);
            if (isLegacy(sharedDoc, "format") || incompleteUpgrade(sharedPath, sharedDoc)) {
                sharedKits = upgradeShared(sharedDoc, generation, tally);
                sharedChanged = true;
            } else if (sharedDoc != null && new JsonPrimitive(SaveSchema.VERSION).equals(sharedDoc.get("format"))
                    && sharedDoc.get("settings") instanceof JsonObject settings) {
                sharedChanged = upgradeGenerations(settings, generation, tally);
            }
            if (generation != null && worldChanged && worldDoc != null && worldDoc.get(PRESETS) instanceof JsonObject presets && sharedActive(sharedDoc)) {
                JsonObject settings = sharedDoc.getAsJsonObject("settings");
                JsonObject before = settings.deepCopy();
                if (settings.get(PRESETS) instanceof JsonObject live) tally.kept += mergeMissing(live, presets);
                else if (settings.has(PRESETS)) settings.add(PRESETS, presets.deepCopy());
                sharedChanged |= !before.equals(settings);
            }
        }

        // 3. 旧 kits 先共享后存档并进各玩家文档
        Map<UUID, JsonObject> playerDocs = new LinkedHashMap<>();
        List<JsonObject> kitSources = new ArrayList<>(List.of(sharedKits, worldKits, oldKits));
        kitSources.removeIf(JsonObject::isEmpty);
        if (store != null && !kitSources.isEmpty()) {
            Set<UUID> owners = discoverPlayers(playersDir, worldDoc, sharedDoc);
            if (actor != null) owners.add(actor);
            for (UUID owner : owners) {
                JsonObject doc = store.require(owner);
                boolean changed = false;
                for (JsonObject kits : kitSources) changed |= mergeIntoPlayer(doc, kits, tally);
                if (changed) playerDocs.put(owner, doc);
            }
        }

        // 4. 依次写盘：前一步写成功后，后一步失败重跑也能从仍是旧版的源文件重新算出来
        for (var entry : playerDocs.entrySet()) store.write(entry.getKey(), entry.getValue());
        if (sharedChanged) {
            backupOnce(sharedPath, ".legacy.bak");
            Files.createDirectories(sharedPath.toAbsolutePath().getParent());
            JsonFiles.writeAtomic(sharedPath, SHARED_GSON.toJson(sharedDoc));
        }
        if (worldChanged) {
            backupOnce(cur, ".legacy.bak");
            if (pendingOld) backupOnce(old, ".bak");
            JsonFiles.writeAtomic(cur, GSON.toJson(worldDoc));
        }
        if (pendingOld) Files.writeString(backupPath(old, DONE), WorldState.FILE, StandardCharsets.UTF_8);
        if (worldChanged || sharedChanged || !playerDocs.isEmpty())
            ModLog.LOG.info("旧版配置已迁移：存档 {}，共享 {}，玩家 {}，保留当前值 {}，kit 冲突 {}，跳过 {}",
                    worldChanged, sharedChanged, playerDocs.size(), tally.kept, tally.kitConflicts, tally.skipped);
        return new Report(worldChanged, sharedChanged, playerDocs.size(), tally.kept, tally.kitConflicts.size(), tally.skipped);
    }

    private static boolean sharedActive(JsonObject shared) {
        if (!(shared.get("settings") instanceof JsonObject)) return false;
        return shared.get("shared") instanceof JsonPrimitive p && p.isBoolean() ? p.getAsBoolean() : ConfigurationScope.DEFAULT_SHARED;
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
        for (var key : SaveSchema.WORLD) if (doc.has(key.name())) return true;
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

    private static JsonObject readObject(Path path) throws IOException {
        return GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), JsonObject.class);
    }

    private static Path backupPath(Path source, String suffix) {
        return source.resolveSibling(source.getFileName().toString() + suffix);
    }

    /** 迁前备份一次，已存在同名备份时不覆盖最初原件。 */
    static void backupOnce(Path source, String suffix) throws IOException {
        if (source == null || Files.notExists(source)) return;
        Path backup = backupPath(source, suffix);
        if (Files.notExists(backup)) {
            Files.copy(source, backup, StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    /** 升级旧版 playerecho.json / fakesoldiers.json 到 1.0.0，并提取需迁入 PlayerStore 的旧个人套件键。 */
    public static JsonObject upgradeWorld(JsonObject doc, ToIntFunction<JsonObject> generation, Tally tally) {
        doc.addProperty(SaveSchema.VERSION_KEY, SaveSchema.VERSION);
        doc.remove("leaderClick");
        doc.remove("hostileTeams");
        upgradeGenerations(doc, generation, tally);
        return extractLegacyPlayerKeys(doc);
    }

    private static boolean upgradeGenerations(JsonObject doc, ToIntFunction<JsonObject> generation, Tally tally) {
        boolean changed = false;
        if (generation != null) for (String root : GENERATION_ROOTS)
            if (doc.get(root) instanceof JsonObject tree) changed |= upgradeTree(tree, generation, tally);
        return changed;
    }

    private static boolean upgradeTree(JsonObject node, ToIntFunction<JsonObject> generation, Tally tally) {
        int skipped = generation.applyAsInt(node);
        boolean changed = skipped >= 0;
        if (changed) tally.skipped += skipped;
        for (var child : node.entrySet())
            if (child.getValue() instanceof JsonObject o) changed |= upgradeTree(o, generation, tally);
        return changed;
    }

    /**
     * 把 old 并入 cur，返回保留 cur 值的冲突数：old 的占位值不带进来；cur 缺的或只是占位的取 old；两边都是对象逐键递归；
     * 编制（带 positions 的对象，即生成预设或打击设置）整块处理，见 mergeBlock；其余不同值保留 cur。
     */
    static int mergeMissing(JsonObject cur, JsonObject old) {
        int kept = 0;
        for (var entry : old.entrySet()) {
            JsonElement ov = entry.getValue();
            if (placeholder(ov)) continue;
            JsonElement cv = cur.get(entry.getKey());
            if (block(ov) || block(cv)) kept += mergeBlock(cur, entry.getKey(), cv, ov);
            else if (placeholder(cv)) cur.add(entry.getKey(), ov.deepCopy());
            else if (cv instanceof JsonObject co && ov instanceof JsonObject oo) kept += mergeMissing(co, oo);
            else if (!cv.equals(ov)) kept++;
        }
        return kept;
    }

    /** cur 的编制为空就整块取 old，否则整块保留 cur、不同时记一次冲突；块里再套着编制的子对象（如别的军队）照常递归 */
    private static int mergeBlock(JsonObject parent, String key, JsonElement cv, JsonElement ov) {
        if (!(ov instanceof JsonObject oo)) return cv.equals(ov) ? 0 : 1;
        if (!(cv instanceof JsonObject co)) {
            if (!placeholder(cv)) return 1;
            parent.add(key, oo.deepCopy());
            return 0;
        }
        boolean curEmpty = placeholder(co.get("positions")) && placeholder(co.get("botTemplates"));
        boolean replace = curEmpty && block(oo);
        int kept = !curEmpty && block(oo) && !own(co).equals(own(oo)) ? 1 : 0;
        for (var entry : oo.entrySet()) {
            boolean nested = entry.getValue() instanceof JsonObject child && holdsBlock(child);
            if (nested && co.get(entry.getKey()) instanceof JsonObject curChild) kept += mergeMissing(curChild, (JsonObject) entry.getValue());
            else if (replace || nested && placeholder(co.get(entry.getKey()))) co.add(entry.getKey(), entry.getValue().deepCopy());
        }
        return kept;
    }

    private static boolean block(JsonElement e) {
        return e instanceof JsonObject o && o.has("positions");
    }

    private static boolean holdsBlock(JsonObject o) {
        for (var entry : o.entrySet())
            if (entry.getValue() instanceof JsonObject child && (block(child) || holdsBlock(child))) return true;
        return false;
    }

    private static JsonObject own(JsonObject block) {
        JsonObject out = block.deepCopy();
        out.entrySet().removeIf(e -> e.getValue() instanceof JsonObject child && holdsBlock(child));
        return out;
    }

    /** 占位 = 缺失、null、空数组，或只含占位值的对象（如 0 名时存下的生成预设 {positions: [], botTemplates: []}） */
    static boolean placeholder(JsonElement e) {
        if (e == null || e.isJsonNull()) return true;
        if (e instanceof JsonArray a) return a.isEmpty();
        if (!(e instanceof JsonObject o)) return false;
        for (var v : o.entrySet()) if (!placeholder(v.getValue())) return false;
        return true;
    }

    /** 升级旧版 config-scope.json（如 format: 1）到 1.0.0，清理 settings 中已迁走或废弃的键，返回提取出的旧个人套件键。 */
    public static JsonObject upgradeShared(JsonObject doc, ToIntFunction<JsonObject> generation, Tally tally) {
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
        upgradeGenerations(settings, generation, tally);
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

    /** 同名 kit 或同键 override 保留 target 已有的，内容不同时记进 tally.kitConflicts */
    static boolean mergeIntoPlayer(JsonObject target, JsonObject legacy, Tally tally) {
        boolean changed = false;
        // 1. kits（数组，按 name 去重，编号冲突自动顺延）
        if (legacy.get("kits") instanceof JsonArray oldKits && !oldKits.isEmpty()) {
            JsonArray curKits = target.get("kits") instanceof JsonArray a ? a : new JsonArray();
            Map<String, JsonObject> names = new LinkedHashMap<>();
            Set<Integer> usedNos = new LinkedHashSet<>();
            int maxNo = target.get("kitNextNo") instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() - 1 : 0;
            for (JsonElement el : curKits) {
                if (el instanceof JsonObject k) {
                    if (k.get("name") instanceof JsonPrimitive n && n.isString()) names.put(n.getAsString(), k);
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
                if (name != null && names.containsKey(name)) {
                    if (!withoutNo(names.get(name)).equals(withoutNo(oldKit))) tally.kitConflicts.add("kit " + name);
                    continue;
                }
                JsonObject copy = oldKit.deepCopy();
                int no = copy.get("no") instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() : 0;
                if (no < 1 || usedNos.contains(no)) {
                    no = maxNo + 1;
                    copy.addProperty("no", no);
                }
                usedNos.add(no);
                if (no > maxNo) maxNo = no;
                if (name != null) names.put(name, copy);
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
                } else if (!curMap.get(entry.getKey()).equals(entry.getValue())) tally.kitConflicts.add(key + " " + entry.getKey());
            }
            if (mapChanged) {
                target.add(key, curMap);
                changed = true;
            }
        }
        return changed;
    }

    private static JsonObject withoutNo(JsonObject kit) {
        JsonObject out = kit.deepCopy();
        out.remove("no");
        return out;
    }
}
