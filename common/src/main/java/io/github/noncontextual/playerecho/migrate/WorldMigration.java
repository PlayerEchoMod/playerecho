package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.KitIds;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * playerecho.json（与共享配置 settings，同一套键）v1（rc.4）→ v2（ontology §7）：
 * nullEra → nullPreset；leaderOrders.&lt;军&gt;.era → preset，representedArmy.period → preset，roleSkills → memberGrants；
 * 位置行 rc.4 形状 → 现行（兵种按这支军队当时的时期取 Bot）；0.9.x 兵种数量编制 → positions；supplyJobs 的规格与出生身份；
 * kitEraPreferences、joinNotice 的旧 kit 键；外援账号 aux:&lt;旧 Bot 键&gt;
 */
final class WorldMigration {
    static final String NULL_ERA = "nullEra", NULL_PRESET = "nullPreset", ORDERS = "leaderOrders", MEMBER_GRANTS = io.github.noncontextual.playerecho.world.SettingKey.ROLE_SKILL.save;
    private static final List<String> GENERATIONS = List.of("panelPresets", "strikeSettings", "strikeSlots", "demoBackup", "generationCommits");
    private static final List<String> TEMPLATES = List.of("leaderTemplates", ORDERS);

    private WorldMigration() {}

    static void migrate(JsonObject root, Report report) {
        Map<String, String> eras = eras(root);
        generations(root, eras, report);
        orders(root, report);
        supplyJobs(root, report);
        kitPreferences(root, report);
        joinNotice(root, report);
        accounts(root, report);
    }

    /** 各军队存档里记的时期（迁移前先读下，位置行的兵种按它取 Bot） */
    private static Map<String, String> eras(JsonObject root) {
        Map<String, String> out = new HashMap<>();
        if (Legacy.text(root, NULL_ERA) != null) out.put("null", Legacy.text(root, NULL_ERA));
        if (root.get(ORDERS) instanceof JsonObject orders)
            for (var e : orders.entrySet()) if (e.getValue() instanceof JsonObject o && Legacy.text(o, "era") != null) out.putIfAbsent(e.getKey(), Legacy.text(o, "era"));
        return out;
    }

    private static void generations(JsonObject root, Map<String, String> eras, Report report) {
        for (String key : GENERATIONS) if (root.get(key) instanceof JsonObject tree) walk(tree, key, null, eras, report, true);
        for (String key : TEMPLATES) if (root.get(key) instanceof JsonObject tree) walk(tree, key, null, eras, report, false);
    }

    /** 往下找编制：faction = 路径上最近的一个有兵种表的军队键（没有 = 按 NULL 优先） */
    private static void walk(JsonObject node, String path, String faction, Map<String, String> eras, Report report, boolean generation) {
        if (generation && LegacyGeneration.legacy(node)) LegacyGeneration.upgrade(node, faction, eras.get(faction == null ? "null" : faction), report, path);
        if (!generation) LegacyGeneration.template(node, faction, eras.get(faction == null ? "null" : faction), report, path);
        if (node.get("positions") instanceof JsonArray rows) positions(node, rows, faction, eras.get(faction == null ? "null" : faction), report, path);
        for (var e : node.entrySet()) {
            String next = Legacy.hasTroops(e.getKey()) ? e.getKey() : faction;
            if (e.getValue() instanceof JsonObject child) walk(child, path + "." + e.getKey(), next, eras, report, generation);
            else if (e.getValue() instanceof JsonArray list)
                for (int i = 0; i < list.size(); i++)
                    if (list.get(i) instanceof JsonObject child && !"positions".equals(e.getKey())) walk(child, path + "." + e.getKey() + "[" + i + "]", next, eras, report, generation);
        }
    }

    /** 一份编制的 positions 换成现行形状；认不出的行搬到同级 unmigrated（不丢） */
    static void positions(JsonObject owner, JsonArray rows, String faction, String era, Report report, String where) {
        Rows.Result r = Rows.convert(rows, faction == null ? "null" : faction, era, report, where);
        if (!r.changed()) return;
        Rows.remapSkills(r.rows(), r.merged());
        owner.add("positions", r.rows());
        if (!r.skipped().isEmpty()) owner.add("unmigrated", r.skipped());
        if (owner.get("entrances") instanceof JsonObject entrances) r.merged().keySet().forEach(entrances::remove);
        report.count("位置行");
    }

    private static void orders(JsonObject root, Report report) {
        String nullEra = Legacy.text(root, NULL_ERA);
        if (root.has(NULL_ERA)) {
            root.remove(NULL_ERA);
            if (!root.has(NULL_PRESET)) {
                String leader = Legacy.era("null", nullEra);
                if (leader != null) root.addProperty(NULL_PRESET, leader);
                else report.unresolved(NULL_ERA, "时期 " + nullEra + " 没有对应的领袖");
            }
            report.count("NULL 军时期");
        }
        if (!(root.get(ORDERS) instanceof JsonObject orders)) return;
        for (var e : orders.entrySet()) {
            if (!(e.getValue() instanceof JsonObject army)) continue;
            String faction = e.getKey(), where = ORDERS + "." + faction;
            if (army.get("era") instanceof JsonPrimitive era) {
                army.remove("era");
                if (!"null".equals(faction) && !army.has("preset")) {
                    String leader = Legacy.era(faction, era.getAsString());
                    if (leader != null) army.addProperty("preset", leader);
                    else report.unresolved(where + ".era", "时期 " + era.getAsString() + " 没有对应的领袖");
                }
                report.count("军队时期");
            }
            if (army.get("representedArmy") instanceof JsonObject grant && grant.get("period") instanceof JsonPrimitive period) {
                grant.remove("period");
                if (!grant.has("preset")) {
                    String leader = Legacy.era(Legacy.text(grant, "source"), period.getAsString());
                    if (leader != null) grant.addProperty("preset", leader);
                    else report.unresolved(where + ".representedArmy", "时期 " + period.getAsString() + " 没有对应的领袖");
                }
                report.count("信物来源时期");
            }
            if (army.remove("roleSkills") instanceof JsonArray old) {
                JsonArray grants = army.get(MEMBER_GRANTS) instanceof JsonArray a ? a : new JsonArray();
                for (JsonElement k : old) {
                    String grant = k instanceof JsonPrimitive p && p.isString() ? Legacy.grant(p.getAsString()) : null;
                    if (grant == null) report.unresolved(where + ".roleSkills", String.valueOf(k));
                    else if (!grants.contains(new JsonPrimitive(grant))) grants.add(grant);
                }
                army.add(MEMBER_GRANTS, grants);
                report.count("特殊角色开关");
            }
        }
    }

    /** supplyJobs.&lt;兵&gt;.&lt;一生&gt;.&lt;任务&gt;：规格里的旧键，treatment → 出生身份 seat（rc.4 按记录字段存：领袖 = {as, skills}，外援 = {aux: 账号}）；rank、rankFaction、origin.era 删除 */
    private static void supplyJobs(JsonObject root, Report report) {
        if (!(root.get("supplyJobs") instanceof JsonObject all)) return;
        for (var unit : all.entrySet())
            if (unit.getValue() instanceof JsonObject lives) for (var life : lives.entrySet())
                if (life.getValue() instanceof JsonObject tasks) for (var task : tasks.entrySet())
                    if (task.getValue() instanceof JsonObject job && supplyJob(job)) report.count("补给任务");
    }

    static boolean supplyJob(JsonObject job) {
        JsonObject before = job.deepCopy();
        job.remove("rank");
        job.remove("rankFaction");
        if (job.get("origin") instanceof JsonObject origin) origin.remove("era");
        if (job.get("spec") instanceof JsonObject spec) {
            if (Legacy.text(spec, "profile") != null) spec.addProperty("profile", Legacy.ref(KitIds.Type.STYLE, Legacy.text(spec, "profile")));
            if (Legacy.text(spec, "kit") != null) spec.addProperty("kit", Legacy.kitId(Legacy.text(spec, "kit")));
            if (Legacy.text(spec, "proficiency") != null) spec.addProperty("proficiency", Legacy.ref(KitIds.Type.PROFICIENCY, Legacy.text(spec, "proficiency")));
            if (spec.get("placement") instanceof JsonObject placement) {
                if (Legacy.text(placement, "bot") != null) placement.addProperty("bot", Legacy.ref(KitIds.Type.BOT, Legacy.text(placement, "bot")));
                if (!placement.has("seat") && placement.remove("treatment") instanceof JsonObject t) {
                    JsonObject seat = new JsonObject();
                    seat.addProperty("leader", t.has("leader") || t.has("as"));
                    seat.addProperty("troop", t.has("troop"));
                    if (Legacy.text(t, "aux") != null) seat.addProperty("account", Legacy.aux(Legacy.text(t, "aux")));
                    if (t.get("addItems") instanceof JsonObject items) seat.add("addItems", items);
                    placement.add("seat", seat);
                } else placement.remove("treatment");
            }
        }
        return !job.equals(before);
    }

    /** kitEraPreferences.&lt;玩家&gt;.&lt;家族&gt; = kit：值换现行键，家族取它的 XXX */
    private static void kitPreferences(JsonObject root, Report report) {
        if (!(root.get("kitEraPreferences") instanceof JsonObject all)) return;
        for (var player : all.entrySet()) {
            if (!(player.getValue() instanceof JsonObject choices)) continue;
            JsonObject next = new JsonObject();
            for (var e : choices.entrySet()) {
                if (!(e.getValue() instanceof JsonPrimitive p) || !p.isString()) { next.add(e.getKey(), e.getValue()); continue; }
                String kit = Legacy.kitId(p.getAsString());
                next.addProperty(KitIds.family(kit), kit);
            }
            if (!next.equals(choices)) {
                player.setValue(next);
                report.count("kit 时期偏好");
            }
        }
    }

    /** joinNotice 里按内置 kit id 记的版本（kits、bumps、seen.&lt;玩家&gt;.kits）：键换现行键，同键取大的 */
    private static void joinNotice(JsonObject root, Report report) {
        if (!(root.get("joinNotice") instanceof JsonObject notice)) return;
        boolean changed = rekey(notice, "kits") | rekey(notice, "bumps");
        if (notice.get("seen") instanceof JsonObject seen)
            for (var e : seen.entrySet()) if (e.getValue() instanceof JsonObject player) changed |= rekey(player, "kits");
        if (changed) report.count("进服提示 kit 版本");
    }

    private static boolean rekey(JsonObject owner, String key) {
        if (!(owner.get(key) instanceof JsonObject table)) return false;
        JsonObject next = new JsonObject();
        for (var e : table.entrySet()) {
            String id = Legacy.kitId(e.getKey());
            JsonElement had = next.get(id);
            if (had instanceof JsonPrimitive a && a.isNumber() && e.getValue() instanceof JsonPrimitive b && b.isNumber())
                next.add(id, a.getAsDouble() >= b.getAsDouble() ? a : b);
            else if (had == null || id.equals(e.getKey())) next.add(id, e.getValue());
        }
        if (next.equals(table)) return false;
        owner.add(key, next);
        return true;
    }

    /** 外援账号 aux:&lt;Bot 引用&gt; 出现在编队成员、阵亡记录、补给身份等处：整份里凡是这种字符串（值或键）都换现行 Bot 键 */
    private static void accounts(JsonObject root, Report report) {
        int[] n = {0};
        rewrite(root, n);
        for (int i = 0; i < n[0]; i++) report.count("外援账号");
    }

    private static JsonElement rewrite(JsonElement e, int[] n) {
        if (e instanceof JsonPrimitive p && p.isString() && p.getAsString().startsWith(Legacy.AUX)) {
            String now = Legacy.aux(p.getAsString());
            if (now.equals(p.getAsString())) return e;
            n[0]++;
            return new JsonPrimitive(now);
        }
        if (e instanceof JsonArray a) for (int i = 0; i < a.size(); i++) a.set(i, rewrite(a.get(i), n));
        if (e instanceof JsonObject o) {
            JsonObject next = new JsonObject();
            boolean renamed = false;
            for (var entry : o.entrySet()) {
                String key = entry.getKey().startsWith(Legacy.AUX) ? Legacy.aux(entry.getKey()) : entry.getKey();
                if (!key.equals(entry.getKey())) { renamed = true; n[0]++; }
                next.add(key, rewrite(entry.getValue(), n));
            }
            if (renamed) return next;
            for (var entry : next.entrySet()) o.add(entry.getKey(), entry.getValue());
        }
        return e;
    }
}
