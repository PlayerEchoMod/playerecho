package io.github.noncontextual.playerecho.unit;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonNull;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Stable row identity is independent of candidate, treatment and deployment order. */
public record Position(String id, Value value) {
    public record Troop(String faction, String rank) {
        public static Troop parse(String faction, String key) {
            int slash = key.indexOf('/');
            return slash < 0 ? new Troop(faction, key) : new Troop(key.substring(0, slash), key.substring(slash + 1));
        }
    }

    public static int total(List<Position> rows, String troop) {
        return rows.stream().filter(p -> !p.value.reserve && troop.equals(p.troop())).mapToInt(Position::count).sum();
    }

    /** The card edits one main row, preferring its canonical id. Never overwrite an unrelated id. */
    public static Position editRow(List<Position> rows, Position base) {
        Position first = null;
        for (var row : rows) {
            if (row.value.reserve || !java.util.Objects.equals(row.value.treatment, base.value.treatment)) continue;
            if (row.id.equals(base.id)) return row;
            if (first == null) first = row;
        }
        if (first != null) return first;
        String id = base.id;
        var ids = rows.stream().map(Position::id).collect(java.util.stream.Collectors.toSet());
        for (int i = 2; ids.contains(id); i++) id = base.id + "-" + i;
        return new Position(id, base.value);
    }

    public record Treatment(String troop, String aux, String as, JsonArray skills, JsonObject addItems) {
        public Treatment {
            if ((troop == null ? 0 : 1) + (aux == null ? 0 : 1) + (as == null ? 0 : 1) != 1)
                throw new IllegalArgumentException("treatment");
            if (as != null) skills = skills == null ? new JsonArray() : skills.deepCopy();
            if (addItems != null) addItems = addItems.deepCopy();
        }

        public static Treatment troop(String key) { return new Treatment(key, null, null, null, null); }
        public static Treatment aux(String account) { return new Treatment(null, account, null, null, null); }
        public static Treatment leader(String as, JsonArray skills, JsonObject items) {
            return new Treatment(null, null, as, skills, items);
        }

        JsonObject json() {
            var o = new JsonObject();
            if (troop != null) o.addProperty("troop", troop);
            else if (aux != null) o.addProperty("aux", aux);
            else {
                o.addProperty("leader", true);
                o.addProperty("as", as);
                o.add("skills", skills.deepCopy());
                if (addItems != null) o.add("addItems", addItems.deepCopy());
            }
            return o;
        }

        static Treatment read(JsonObject o) {
            if (o.has("leader")) {
                if (!(o.get("leader") instanceof JsonPrimitive flag) || !flag.isBoolean() || !flag.getAsBoolean()
                        || text(o, "as") == null) throw new IllegalArgumentException("treatment.leader");
            } else if (o.has("as") || o.has("skills") || o.has("addItems")) {
                throw new IllegalArgumentException("treatment");
            }
            return new Treatment(text(o, "troop"), text(o, "aux"), text(o, "as"),
                    o.getAsJsonArray("skills"), o.getAsJsonObject("addItems"));
        }
    }

    public record Value(Treatment treatment, String bot, int count, boolean reserve) {
        public Value {
            if (bot == null && (treatment == null || treatment.troop == null)) throw new IllegalArgumentException("value.bot");
            if (count < 0 || count > 700 || treatment != null && treatment.as != null && count > 1)
                throw new IllegalArgumentException("value.count");
        }
    }

    public Position {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("position.id");
    }

    public static Position troop(String key, int count) {
        return new Position(key, new Value(Treatment.troop(key), null, count, false));
    }

    public static Position bot(String ref, int count) {
        return new Position(ref, new Value(null, ref, count, false));
    }

    public boolean leads() { return value.treatment != null && value.treatment.as != null; }
    public String troop() { return value.treatment == null ? null : value.treatment.troop; }
    public String aux() { return value.treatment == null ? null : value.treatment.aux; }
    public int count() { return value.count; }
    public Position count(int n) { return new Position(id, new Value(value.treatment, value.bot, n, value.reserve)); }
    public Position choose(String ref) { return new Position(id, new Value(value.treatment, ref, count(), value.reserve)); }
    public Position reserve(boolean on) { return new Position(id, new Value(value.treatment, value.bot, count(), on)); }

    public static void set(List<Position> rows, Position row) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).id.equals(row.id)) {
            rows.set(i, row);
            return;
        }
        rows.add(row);
    }

    public static JsonArray json(List<Position> rows) {
        var out = new JsonArray();
        for (Position p : rows) {
            var row = new JsonObject();
            row.addProperty("id", p.id);
            var v = new JsonObject();
            v.add("treatment", p.value.treatment == null ? JsonNull.INSTANCE : p.value.treatment.json());
            v.addProperty("bot", p.value.bot);
            v.addProperty("count", p.count());
            v.addProperty("reserve", p.value.reserve);
            row.add("value", v);
            out.add(row);
        }
        return out;
    }

    public static List<Position> read(JsonArray rows, boolean template) {
        var out = new ArrayList<Position>();
        var seen = new HashSet<String>();
        int leaders = 0, total = 0;
        for (var raw : rows) {
            var row = raw.getAsJsonObject();
            var v = row.getAsJsonObject("value");
            var t = v.get("treatment");
            if (!(v.get("count") instanceof JsonPrimitive count) || !count.isNumber()
                    || !(v.get("reserve") instanceof JsonPrimitive reserve) || !reserve.isBoolean())
                throw new IllegalArgumentException("positions.value");
            var p = new Position(text(row, "id"), new Value(t == null || t.isJsonNull() ? null : Treatment.read(t.getAsJsonObject()),
                    text(v, "bot"), count.getAsBigDecimal().intValueExact(), reserve.getAsBoolean()));
            total += p.count();
            if (!seen.add(p.id) || p.leads() && ++leaders > 1 || template && (p.count() == 0 || total > 700))
                throw new IllegalArgumentException("positions[" + p.id + "]");
            out.add(p);
        }
        return List.copyOf(out);
    }

    private static String text(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) return null;
        if (!(o.get(key) instanceof JsonPrimitive p) || !p.isString() || p.getAsString().isBlank())
            throw new IllegalArgumentException(key);
        return p.getAsString();
    }
}
