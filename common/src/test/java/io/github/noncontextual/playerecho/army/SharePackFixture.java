package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.KitFixtures;
import net.minecraft.server.MinecraftServer;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.noncontextual.playerecho.army.EntryStore.*;

/** 分享包导出与导入的往返夹具；字段约定与验签用 SharePack */
public final class SharePackFixture {
    private static final String BRAIN = SharePack.BRAIN;
    private final MinecraftServer server;

    SharePackFixture(MinecraftServer server) {
        this.server = server;
    }

    private static Table<?> table(String type) {
        return TABLES.stream().filter(t -> t.type().equals(type)).findFirst().orElseThrow(() -> new IllegalArgumentException("type"));
    }

    private static List<String> brainKeys(Table<?> t) {
        return SharePack.brainKeys(t);
    }

    JsonObject export(JsonObject root, Table<?> type, String ref) {
        root = root.deepCopy();
        return normalizedExport(root, type, ref);
    }

    private JsonObject normalizedExport(JsonObject root, Table<?> type, String ref) {
        JsonArray entries = new JsonArray();
        var ids = new HashMap<String, String>();
        class Writer {
            String visit(Table<?> t, String path, String id) {
                String preset = PresetCatalog.id(id);
                String key = t.type() + ":" + id;
                if (ids.containsKey(key)) return ids.get(key);
                boolean top = entries.isEmpty();
                JsonObject row;
                if (preset != null) {
                    if (!PresetCatalog.known(t.type(), id)) throw new IllegalArgumentException(path);
                    if (t == KITS && (KitStore.hasOverride(root, preset) || random(root, preset) != null || top)) {
                        row = KitFixtures.copyBuiltin(server, root, preset);
                    } else if (t == BOTS) {
                        row = BOTS.encode().apply(PresetCatalog.bots().get(id));
                    } else if (!top) return id;
                    else if (t == STYLES) {
                        row = new JsonObject();
                        row.addProperty("base", id);
                        row.addProperty("name", preset);
                    } else if (t == PROFICIENCIES) row = PROFICIENCIES.encode().apply(PresetCatalog.proficiencies().get(id));
                    else throw new IllegalArgumentException(path);
                } else {
                    var saved = raw(root, t, PresetCatalog.customNo(id));
                    if (saved == null) throw new IllegalArgumentException(path);
                    row = saved.deepCopy();
                }
                if (entries.size() >= 1024) throw new IllegalArgumentException("entries");
                for (String field : List.copyOf(row.keySet())) if (!SharePack.fields(t).contains(field)) row.remove(field);
                if (t == KITS) {
                    var random = random(root, preset == null ? id : preset);
                    if (random != null) row.add("random", random);
                }
                String local = "local:e" + (ids.size() + 1);
                ids.put(key, local);
                JsonObject out = new JsonObject();
                entries.add(out);
                out.addProperty("id", local);
                out.addProperty("type", t.type());
                out.addProperty("format", 1);
                JsonObject value = references(t, row, this::visit);
                if (!brainKeys(t).isEmpty()) {
                    JsonObject brain = new JsonObject();
                    for (String k : brainKeys(t)) if (value.has(k)) brain.add(k, value.remove(k));
                    value.add(BRAIN, brain);
                }
                value.entrySet().forEach(e -> out.add(e.getKey(), e.getValue()));
                return local;
            }
        }
        JsonObject pack = new JsonObject();
        pack.addProperty("format", 1);
        pack.addProperty("root", new Writer().visit(type, "root", ref));
        pack.add("entries", entries);
        install(new JsonObject(), pack);
        return pack;
    }

    private static JsonElement random(JsonObject root, String id) {
        return root.get(KitRandom.KEY) instanceof JsonObject bindings ? bindings.get(id) : null;
    }

    private record Entry(Table<?> type, String ref) {}

    String install(JsonObject root, JsonObject pack) {
        if (!version(pack) || pack.size() != 3 || !(pack.get("entries") instanceof JsonArray entries)
                || entries.isEmpty() || entries.size() > 1024) throw new IllegalArgumentException("format / entries");
        depth(pack, 1);
        if (pack.toString().getBytes(StandardCharsets.UTF_8).length > 4 * 1024 * 1024) throw new IllegalArgumentException("capacity");
        Map<String, JsonObject> index = new LinkedHashMap<>();
        for (var e : entries) {
            JsonObject row = e.getAsJsonObject();
            String id = str(row, "id");
            if (id == null || !id.matches("local:[a-zA-Z0-9_-]{1,64}") || index.put(id, row) != null)
                throw new IllegalArgumentException("entries[" + index.size() + "].id");
        }
        JsonObject copy = root.deepCopy();
        Map<String, Entry> done = new HashMap<>();
        Set<String> visiting = new HashSet<>();
        class Reader {
            int edges;

            String visit(Table<?> t, String path, String ref) {
                if (++edges > 8193 || visiting.size() > 40) throw new IllegalArgumentException(path + ".capacity");
                if (PresetCatalog.known(t.type(), ref)) return ref;
                JsonObject raw = index.get(ref);
                if (raw == null || !t.type().equals(str(raw, "type")) || !version(raw))
                    throw new IllegalArgumentException(path + ": " + ref);
                if (done.containsKey(ref)) return done.get(ref).ref();
                if (!visiting.add(ref)) throw new IllegalArgumentException(path + ".cycle");
                JsonObject row = unpack(t, raw);
                JsonObject mapped = references(t, row, (target, field, id) -> visit(target, path + "." + field, id));
                JsonElement random = t == KITS ? mapped.remove("random") : null;
                int no = insert(copy, t, mapped, path);
                if (no == 0) throw new IllegalArgumentException(path + ".no");
                String id = PresetCatalog.CUSTOM + no;
                if (random != null) {
                    if (!copy.has(KitRandom.KEY)) copy.add(KitRandom.KEY, new JsonObject());
                    copy.getAsJsonObject(KitRandom.KEY).add(id, random);
                }
                done.put(ref, new Entry(t, id));
                visiting.remove(ref);
                return id;
            }
        }
        String id = str(pack, "root");
        if (!index.containsKey(id)) throw new IllegalArgumentException("root");
        String result;
        try {
            result = new Reader().visit(table(str(index.get(id), "type")), "root", id);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("root: " + invalid.getMessage(), invalid);
        }
        copy.entrySet().forEach(e -> root.add(e.getKey(), e.getValue()));
        return result;
    }

    private static void depth(JsonElement value, int level) {
        if (value.isJsonPrimitive() || value.isJsonNull()) return;
        if (level > 40) throw new IllegalArgumentException("depth");
        if (value instanceof JsonArray array) array.forEach(e -> depth(e, level + 1));
        else value.getAsJsonObject().entrySet().forEach(e -> depth(e.getValue(), level + 1));
    }

    private static JsonObject unpack(Table<?> t, JsonObject raw) {
        JsonObject row = raw.deepCopy();
        for (String key : List.of("type", "format", "id")) row.remove(key);
        if (!brainKeys(t).isEmpty()) {
            JsonObject brain = row.remove(BRAIN).getAsJsonObject();
            if (brain.has("vocabulary") && brain.remove("vocabulary").getAsInt() != 1) throw new IllegalArgumentException("vocabulary");
            for (var e : brain.entrySet()) {
                if (row.has(e.getKey()) || !brainKeys(t).contains(e.getKey())) throw new IllegalArgumentException(BRAIN + e.getKey());
                row.add(e.getKey(), e.getValue());
            }
        }
        Set<String> allowed = SharePack.fields(t);
        for (String key : row.keySet()) if (!allowed.contains(key)) throw new IllegalArgumentException(t.type() + "." + key);
        checkName(str(row, "name"));
        return row;
    }

    private <T> int insert(JsonObject root, Table<T> t, JsonObject row, String path) {
        if (row.has("icon")) SharePack.checkIcon(str(row, "icon"));
        if (t == KITS) KitFixtures.checkShared(server, row);
        if (t == RULES) NameRules.rule("share", row.getAsJsonObject("rule"));
        if (t == SKINS) {
            if (!(row.get("signed") instanceof JsonObject signed)) throw new IllegalArgumentException(path + ".signed");
            SharePack.verify(server, signed);
        }
        if (t == PLANS) KitRandom.checkChanges(row.getAsJsonObject("changes"));
        return add(root, t, t.decode().apply(row));
    }
}
