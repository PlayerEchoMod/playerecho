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
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new IllegalStateException("presets.json", e);
        }
    }

    public static JsonObject definitions() { return DATA.deepCopy(); }

    public record Candidate(String ref, double weight) {}

    public static List<Candidate> candidates(String key, JsonElement value) {
        if (value instanceof JsonPrimitive p && p.isString()) return List.of(new Candidate(p.getAsString(), 1));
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
