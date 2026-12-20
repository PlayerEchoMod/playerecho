package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.KitIds;

import java.util.List;
import java.util.Map;

/**
 * 玩家分区 presets.json v1（rc.4）→ v2（ontology §7）：kitOverrides / kitRandom / kitCells 的旧 kit 键；Bot、打法表行里的旧引用；
 * 自建召唤模板 schema 4 → 5；factionOverrides 的兵种替换按兵种键 → 按兵种 Bot，模板覆盖里的旧 Bot 键。
 * 自建条目 custom:&lt;编号&gt; 的改名（custom:&lt;玩家名&gt;.k&lt;编号&gt;）等自建键格式落地后再加一版
 */
final class PlayerMigration {
    static final String OVERRIDES = "factionOverrides";

    private PlayerMigration() {}

    static void migrate(JsonObject root, Report report) {
        for (String key : List.of("kitOverrides", "kitRandom", "kitCells")) rekey(root, key, report);
        tables(root, report);
        templates(root, report);
        overrides(root, report);
    }

    /** 按内置 kit id 记的表：键换现行键；新旧键都有时留现行键那份，旧的记日志 */
    private static void rekey(JsonObject root, String key, Report report) {
        if (!(root.get(key) instanceof JsonObject table)) return;
        JsonObject next = new JsonObject();
        for (var e : table.entrySet()) {
            String id = Legacy.kitId(e.getKey());
            if (!id.equals(e.getKey()) && table.has(id)) {
                report.unresolved(key + "." + e.getKey(), "与现行键 " + id + " 重复，保留现行键那份");
                continue;
            }
            next.add(id, e.getValue());
            if (!id.equals(e.getKey())) report.count(key);
        }
        if (!next.equals(table)) root.add(key, next);
    }

    /** bots / styles 表（EntryStore {format, nextNo, rows}）行里的 kit、style、proficiency、naming、base 引用；nameRules 表行里旧的 Wraith 池写法 */
    private static void tables(JsonObject root, Report report) {
        table(root, "bots", Map.of("kit", KitIds.Type.KIT, "style", KitIds.Type.STYLE, "proficiency", KitIds.Type.PROFICIENCY, "naming", KitIds.Type.NAMING), report);
        table(root, "styles", Map.of("base", KitIds.Type.STYLE), report);
        if (root.get("nameRules") instanceof JsonObject t && t.get("rows") instanceof JsonArray rows)
            for (JsonElement raw : rows) if (raw instanceof JsonObject row && wraithPool(row)) report.count("nameRules 行");
    }

    /** v2 → v3：只改起名引用（Bot 行的 naming、自建起名规则的 @wraith）；对已是新键的分区不改任何东西 */
    static void naming(JsonObject root, Report report) {
        table(root, "bots", Map.of("naming", KitIds.Type.NAMING), report);
        if (root.get("nameRules") instanceof JsonObject t && t.get("rows") instanceof JsonArray rows)
            for (JsonElement raw : rows) if (raw instanceof JsonObject row && wraithPool(row)) report.count("nameRules 行");
    }

    /** 旧 Wraith 池（faction_kits.json roles，规则里写 names: "@wraith"）→ 它现在那条内置规则（key_aliases naming.pool）的名字池副本 */
    static final String OLD_WRAITH_POOL = "@wraith";

    static boolean wraithPool(JsonObject row) {
        if (!(row.get("rule") instanceof JsonObject rule) || !(rule.get("names") instanceof JsonPrimitive p) || !OLD_WRAITH_POOL.equals(p.getAsString())) return false;
        rule.add("names", KitIds.nameRules().getAsJsonObject(KitIds.canonical(KitIds.Type.NAMING, "pool")).get("names").deepCopy());
        return true;
    }

    private static void table(JsonObject root, String key, Map<String, KitIds.Type> fields, Report report) {
        if (!(root.get(key) instanceof JsonObject t) || !(t.get("rows") instanceof JsonArray rows)) return;
        for (JsonElement raw : rows)
            if (raw instanceof JsonObject row && refs(row, fields)) report.count(key + " 行");
    }

    /** 这些字段（字符串、数组或 kit 组合的键）里的 preset: 旧键换现行键 */
    static boolean refs(JsonObject row, Map<String, KitIds.Type> fields) {
        boolean changed = false;
        for (var f : fields.entrySet()) {
            if (!row.has(f.getKey())) continue;
            JsonElement now = refs(row.get(f.getKey()), f.getValue());
            if (!now.equals(row.get(f.getKey()))) {
                row.add(f.getKey(), now);
                changed = true;
            }
        }
        return changed;
    }

    static JsonElement refs(JsonElement e, KitIds.Type type) {
        if (e instanceof JsonPrimitive p && p.isString()) {
            String s = p.getAsString();
            return s.startsWith(KitIds.PRESET) ? new JsonPrimitive(Legacy.ref(type, s)) : e;
        }
        if (e instanceof JsonArray a) {
            JsonArray out = new JsonArray();
            for (JsonElement x : a) out.add(refs(x, type));
            return out;
        }
        if (e instanceof JsonObject o) {
            // kit 组合 {引用: 权重}：键是引用；两个旧键换成同一现行键时权重相加
            JsonObject out = new JsonObject();
            for (var x : o.entrySet()) {
                String key = x.getKey().startsWith(KitIds.PRESET) ? Legacy.ref(type, x.getKey()) : x.getKey();
                JsonElement value = refs(x.getValue(), type);
                if (out.get(key) instanceof JsonPrimitive a && a.isNumber() && value instanceof JsonPrimitive b && b.isNumber())
                    value = new JsonPrimitive(a.getAsDouble() + b.getAsDouble());
                out.add(key, value);
            }
            return out;
        }
        return e;
    }

    /** factionTemplates 里 schema 4 的模板 */
    private static void templates(JsonObject root, Report report) {
        if (root.get("factionTemplates") instanceof JsonObject all) find(all, "factionTemplates", report);
    }

    private static void find(JsonObject node, String path, Report report) {
        if (node.get("schema") instanceof JsonPrimitive p && p.isNumber() && p.getAsInt() == Templates.LEGACY) {
            Templates.migrate(node, report, path);
            return;
        }
        for (var e : node.entrySet()) if (e.getValue() instanceof JsonObject child) find(child, path + "." + e.getKey(), report);
    }

    /**
     * factionOverrides.factions.&lt;阵营&gt;.replace / remove：键从兵种（soldier）换成那个兵种在各时期的兵种 Bot；
     * templates.&lt;模板&gt;.squads[i].positions 的补丁 {id, value: {bot, count}} 里的旧 Bot 键换现行键
     */
    private static void overrides(JsonObject root, Report report) {
        if (!(root.get(OVERRIDES) instanceof JsonObject overrides)) return;
        if (overrides.get("factions") instanceof JsonObject factions)
            for (var f : factions.entrySet()) {
                if (!(f.getValue() instanceof JsonObject table)) continue;
                String where = OVERRIDES + ".factions." + f.getKey();
                if (table.get("replace") instanceof JsonObject replace) {
                    JsonObject next = new JsonObject();
                    for (var e : replace.entrySet()) {
                        String to = e.getValue() instanceof JsonPrimitive p && p.isString() ? Legacy.ref(KitIds.Type.BOT, p.getAsString()) : null;
                        List<String> bots = troops(f.getKey(), e.getKey());
                        if (bots.isEmpty() || to == null) {
                            report.unresolved(where + ".replace", e.getKey() + " → " + e.getValue());
                            next.add(e.getKey(), e.getValue());
                        } else for (String bot : bots) next.addProperty(bot, to);
                    }
                    if (!next.equals(replace)) { table.add("replace", next); report.count("兵种替换"); }
                }
                if (table.get("remove") instanceof JsonArray remove) {
                    JsonArray next = new JsonArray();
                    for (JsonElement e : remove) {
                        List<String> bots = e instanceof JsonPrimitive p && p.isString() ? troops(f.getKey(), p.getAsString()) : List.of();
                        if (bots.isEmpty()) { report.unresolved(where + ".remove", String.valueOf(e)); next.add(e); }
                        else for (String bot : bots) if (!next.contains(new JsonPrimitive(bot))) next.add(bot);
                    }
                    if (!next.equals(remove)) { table.add("remove", next); report.count("兵种移除"); }
                }
            }
        if (overrides.get("templates") instanceof JsonObject templates)
            for (var t : templates.entrySet())
                if (t.getValue() instanceof JsonObject saved && saved.get("squads") instanceof JsonArray squads)
                    for (int q = 0; q < squads.size(); q++)
                        if (squads.get(q) instanceof JsonObject group && group.get("positions") instanceof JsonArray patches) {
                            for (int i = 0; i < patches.size(); i++) {
                                if (!(patches.get(i) instanceof JsonObject patch)) continue;
                                JsonObject value = patch.get("value") instanceof JsonObject v ? v : null;
                                if (value == null || Legacy.text(value, "bot") == null) continue;
                                String bot = Legacy.ref(KitIds.Type.BOT, Legacy.text(value, "bot"));
                                if (!bot.equals(Legacy.text(value, "bot"))) { value.addProperty("bot", bot); report.count("模板覆盖"); }
                            }
                            merged(group, patches, Legacy.mergedRows(t.getKey()), q, report, OVERRIDES + ".templates." + t.getKey() + ".squads[" + q + "]");
                        }
    }

    /**
     * 内置模板的预备行已并进主行（rc.4 r1 → 现行 m1，主行人数 main）：覆盖改指并入的行，人数 = main + 覆盖的预备人数；
     * 换成别的 Bot 的（一行一种 Bot，表达不了「只换预备那部分」）或并入的行已有覆盖的，搬到同级 unmigrated 并记下
     */
    private static void merged(JsonObject group, JsonArray patches, JsonObject table, int squad, Report report, String where) {
        if (table.isEmpty()) return;
        JsonArray kept = new JsonArray(), moved = group.get("unmigrated") instanceof JsonArray u ? u : new JsonArray();
        boolean changed = false;
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (JsonElement raw : patches) if (raw instanceof JsonObject p && Legacy.text(p, "id") != null) ids.add(Legacy.text(p, "id"));
        for (JsonElement raw : patches) {
            String id = raw instanceof JsonObject p ? Legacy.text(p, "id") : null;
            JsonObject into = id == null ? null : table.get(squad == 0 ? id : squad + "/" + id) instanceof JsonObject m ? m : null;
            if (into == null) { kept.add(raw); continue; }
            changed = true;
            JsonObject patch = raw.getAsJsonObject(), value = patch.get("value") instanceof JsonObject v ? v : new JsonObject();
            String host = Legacy.text(into, "into"), bot = Legacy.text(value, "bot");
            if (ids.contains(host) || bot != null && !bot.equals(Legacy.text(into, "bot"))) {
                report.unresolved(where, "预备行 " + id + " 已并入 " + host + "，" + (ids.contains(host) ? host + " 另有覆盖" : "换 Bot 只能整行换") + "：" + patch);
                moved.add(patch);
                continue;
            }
            JsonObject next = new JsonObject();
            next.addProperty("id", host);
            JsonObject nv = value.deepCopy();
            if (value.get("count") instanceof JsonPrimitive c && c.isNumber()) nv.addProperty("count", into.get("main").getAsInt() + c.getAsInt());
            next.add("value", nv);
            ids.add(host);
            kept.add(next);
            report.count("模板覆盖");
        }
        if (!changed) return;
        group.add("positions", kept);
        if (!moved.isEmpty()) group.add("unmigrated", moved);
    }

    /** 已是 Bot 键的原样（现行形状，重跑不变）；兵种键换成各时期的兵种 Bot */
    private static List<String> troops(String faction, String key) {
        if (key.startsWith(KitIds.PRESET)) return List.of(key);
        return Legacy.troops(faction, key);
    }
}
