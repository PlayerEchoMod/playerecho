package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.KitIds;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * rc.4 位置行 {id, value: {treatment, bot, count, reserve}} → 现行 {id, bot, count, field?, lead?}（protocols_1217 §2、§7）：
 * 兵种行按阵营与时期查兵种 Bot；主行与同 Bot 的预备行合成一行（count = 两行之和，field = 主行人数），没有主行的预备行 field = 1
 * （rc.4 里它随补兵陆续出场；field 0 在 §9 下永远不出，同内置 JamatoP 指挥官 3 / 1）；
 * 领袖行的 treatment.skills / addItems 进 lead；外援行 id aux:&lt;旧 Bot 键&gt; 换成现行键。已是现行形状的行只换旧 Bot 键
 */
final class Rows {
    /** rows = 现行形状；merged = 并掉的预备行 id → 并入的行 id；skipped = 认不出、原样留在 unmigrated 里的行 */
    record Result(JsonArray rows, Map<String, String> merged, JsonArray skipped, boolean changed) {}

    private Rows() {}

    static boolean legacy(JsonArray rows) {
        for (JsonElement raw : rows) if (raw instanceof JsonObject row && row.get("value") instanceof JsonObject) return true;
        return false;
    }

    static Result convert(JsonArray rows, String faction, String era, Report report, String where) {
        var out = new ArrayList<JsonObject>();
        var merged = new LinkedHashMap<String, String>();
        var skipped = new JsonArray();
        boolean changed = false;
        for (JsonElement raw : rows) {
            if (!(raw instanceof JsonObject row)) { skipped.add(raw); changed = true; continue; }
            if (!(row.get("value") instanceof JsonObject v)) {
                JsonObject now = row.deepCopy();
                if (Legacy.text(now, "bot") != null) now.addProperty("bot", Legacy.ref(KitIds.Type.BOT, Legacy.text(now, "bot")));
                if (Legacy.text(now, "id") != null) now.addProperty("id", Legacy.aux(Legacy.text(now, "id")));
                changed |= !now.equals(row);
                out.add(now);
                continue;
            }
            changed = true;
            JsonObject now = legacyRow(row, v, faction, era, report, where);
            if (now == null) {
                report.unresolved(where, "位置行 " + row + "：兵种查不到 Bot");
                skipped.add(row);
                continue;
            }
            boolean reserve = v.get("reserve") instanceof JsonPrimitive r && r.isBoolean() && r.getAsBoolean();
            if (reserve && !now.has("lead")) {
                JsonObject host = null;
                for (JsonObject m : out)
                    if (!m.has("lead") && now.get("bot").equals(m.get("bot")) && !merged.containsValue(Legacy.text(m, "id")) && !m.has("field")) { host = m; break; }
                if (host != null) {
                    int main = host.get("count").getAsInt();
                    host.addProperty("count", main + now.get("count").getAsInt());
                    host.addProperty("field", main);
                    merged.put(Legacy.text(now, "id"), Legacy.text(host, "id"));
                    continue;
                }
                now.addProperty("field", reserveOnlyField(now.get("count").getAsInt()));
            }
            out.add(now);
        }
        JsonArray array = new JsonArray();
        out.forEach(array::add);
        return new Result(array, Map.copyOf(merged), skipped, changed);
    }

    /** 没有同 Bot 主行的 rc.4 预备行迁移后的维持在场：1（不超过总数）。召唤模板与旧 bosses 文件两条迁移路径共用 */
    static int reserveOnlyField(int count) {
        return Math.min(1, count);
    }

    /** rc.4 领袖配方里的门技能（补兵、弹出波、突袭、防空门）在现行形状归军队文件 gateSkills，配方表不收：去掉，逐条记下 */
    static final java.util.Set<String> GATE_SKILLS = java.util.Set.of("gate.reinforce", "gate.popWave", "gate.raid", "antiMaceGate");

    static JsonArray skills(JsonArray in, Report report, String where) {
        JsonArray out = new JsonArray();
        for (JsonElement s : in) {
            String id = s instanceof JsonObject o ? Legacy.text(o, "ability") : s instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null;
            if (id != null && GATE_SKILLS.contains(id)) report.unresolved(where + ".lead.skills", id + "：门技能归军队文件 gateSkills，自建模板不再带");
            else out.add(s.deepCopy());
        }
        return out;
    }

    private static JsonObject legacyRow(JsonObject row, JsonObject v, String faction, String era, Report report, String where) {
        String id = Legacy.text(row, "id");
        if (id == null || !(v.get("count") instanceof JsonPrimitive count) || !count.isNumber()) return null;
        String bot = Legacy.text(v, "bot");
        JsonObject lead = null;
        if (v.get("treatment") instanceof JsonObject t) {
            if (t.has("leader") || t.has("as")) {
                lead = new JsonObject();
                lead.add("skills", skills(t.get("skills") instanceof JsonArray s ? s : new JsonArray(), report, where));
                if (t.get("addItems") instanceof JsonObject items) lead.add("addItems", items.deepCopy());
            } else if (bot == null && Legacy.text(t, "troop") != null)
                bot = Legacy.troop(faction, era, Legacy.text(t, "troop"), true);
        }
        if (bot == null) return null;
        JsonObject out = new JsonObject();
        out.addProperty("id", Legacy.aux(id));
        out.addProperty("bot", Legacy.ref(KitIds.Type.BOT, bot));
        out.addProperty("count", count.getAsInt());
        if (lead != null) out.add("lead", lead);
        return out;
    }

    /** 预备行并进主行后，领袖配方 positions 里的旧行 id 换成并入的行 */
    static void remapSkills(JsonArray rows, Map<String, String> merged) {
        if (merged.isEmpty()) return;
        for (JsonElement raw : rows)
            if (raw instanceof JsonObject row && row.get("lead") instanceof JsonObject lead && lead.get("skills") instanceof JsonArray skills)
                remap(skills, merged);
    }

    static void remap(JsonArray skills, Map<String, String> merged) {
        for (JsonElement skill : skills)
            if (skill instanceof JsonObject o && o.get("positions") instanceof JsonObject counts) {
                JsonObject next = new JsonObject();
                counts.entrySet().forEach(e -> next.add(merged.getOrDefault(e.getKey(), e.getKey()), e.getValue()));
                o.add("positions", next);
            }
    }

    static List<String> ids(JsonArray rows) {
        List<String> out = new ArrayList<>();
        for (JsonElement raw : rows) if (raw instanceof JsonObject o && Legacy.text(o, "id") != null) out.add(Legacy.text(o, "id"));
        return out;
    }
}
