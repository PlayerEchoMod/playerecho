package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.ArrayList;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class PresetDefs {
    private PresetDefs() {}

    private static final JsonObject DATA = load();

    private static JsonObject load() {
        try (var in = PresetDefs.class.getResourceAsStream("/fakesoldiers/presets.json")) {
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject styles = root.getAsJsonObject("styles"), whole = new JsonObject();
            styles.keySet().forEach(id -> whole.add(id, inherited(styles, id, 0)));
            root.add("styles", whole);
            return root;
        } catch (Exception e) {
            throw new IllegalStateException("presets.json", e);
        }
    }

    private static final String BASE = "base";
    private static final int DEPTH = 3;

    /** 内置打法写了 base（别的内置打法的引用）就只写和它不同的值：对象逐键合并，其余整个替换；名字不继承 */
    static JsonObject inherited(JsonObject styles, String id, int depth) {
        JsonObject own = styles.getAsJsonObject(id);
        if (own == null) throw new IllegalArgumentException("styles: no " + id);
        if (!own.has(BASE)) return own.deepCopy();
        if (depth == DEPTH) throw new IllegalArgumentException("styles." + id + ".base: more than " + DEPTH + " levels or a cycle");
        JsonObject out = inherited(styles, own.get(BASE).getAsString().substring(KitIds.PRESET.length()), depth + 1);
        out.remove("name");
        merge(out, own);
        out.remove(BASE);
        return out;
    }

    private static void merge(JsonObject into, JsonObject own) {
        for (var e : own.entrySet()) {
            if (e.getValue() instanceof JsonObject child && into.get(e.getKey()) instanceof JsonObject old) merge(old, child);
            else into.add(e.getKey(), e.getValue().deepCopy());
        }
    }

    public static JsonObject definitions() { return DATA.deepCopy(); }

    public record Candidate(Ref key, double weight) {
        public Candidate(String ref, double weight) {
            this(new Ref(ref), weight);
        }
    }

    /** 兵种皮肤池（protocols_1217 §8.1）：只有 skin 能写数组，每项一个皮肤引用，最多 256 项 */
    public static final int POOL_MAX = 256;

    public static boolean pool(String key, JsonElement value) {
        return "skin".equals(key) && value instanceof JsonArray;
    }

    public static List<Candidate> candidates(String key, JsonElement value) {
        if (value instanceof JsonPrimitive p && p.isString()) return List.of(new Candidate(p.getAsString(), 1));
        if (pool(key, value)) {
            JsonArray rows = value.getAsJsonArray();
            if (rows.isEmpty() || rows.size() > POOL_MAX) throw new IllegalArgumentException(key);
            List<Candidate> out = new ArrayList<>();
            for (JsonElement raw : rows) {
                if (!(raw instanceof JsonPrimitive p) || !p.isString() || p.getAsString().isBlank()) throw new IllegalArgumentException(key + "[" + out.size() + "]");
                out.add(new Candidate(p.getAsString(), 1));
            }
            return out;
        }
        if (!(value instanceof JsonObject o) || o.size() != 2 || !(o.get("symbols") instanceof JsonObject symbols)
                || symbols.size() != 1 || !(o.get("start") instanceof JsonPrimitive start) || !start.isString()
                || start.getAsString().isBlank() || !(symbols.get(start.getAsString()) instanceof JsonArray rows)
                || rows.isEmpty() || rows.size() > 256) throw new IllegalArgumentException(key);
        List<Candidate> out = new ArrayList<>();
        double sum = 0;
        for (JsonElement raw : rows) {
            if (!(raw instanceof JsonObject row) || row.size() != (row.has("w") ? 2 : 1)
                    || !(row.get("seq") instanceof JsonArray seq) || seq.size() != 1
                    || !(seq.get(0) instanceof JsonObject node) || node.size() != 1
                    || !(node.get(key) instanceof JsonPrimitive p) || !p.isString()
                    || row.has("w") && (!(row.get("w") instanceof JsonPrimitive w) || !w.isNumber()))
                throw new IllegalArgumentException(key + "[" + out.size() + "]");
            double weight = row.get("w") instanceof JsonPrimitive w ? w.getAsDouble() : 1;
            if (weight < 0 || !Double.isFinite(sum += weight)) throw new IllegalArgumentException(key + "[" + out.size() + "].w");
            out.add(new Candidate(p.getAsString(), weight));
        }
        if (sum == 0) throw new IllegalArgumentException(key + ".weights");
        return out;
    }
}
