package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.kits.KitIds;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * rc.4 形状的阵营文件（ranks / eras / roster / persons）与召唤模板（bosses/，schema 4）→ 军队文件 + 编制文件（protocols_1217 §3、§4、§7）。
 * 规则同内置资源第 4 步的转换：召唤模板的领袖行成为军队 leaders 的一项，其余行拆成编制（主行与预备行合并，旧 vanguard 兵种行排前），
 * 兵种行按模板时期取时期 defaults 里的 Bot，abilities = 各时期 features ∪ 阵营 abilities（totemRecall 进 events），领袖按时期顺序排，有地狱门出兵的军队门技能全开，army: none 的模板改为独立 Bot。
 * 兵种表的行为参数（habits、prefs、tier…）与时期名在新形状里没有位置，逐条记进 dropped
 */
public final class LegacyArmies {
    /**
     * files = 相对 data/&lt;ns&gt;/playerecho/ 的路径 → 新文件；soloBots = 召唤名（小写）→ 独立 Bot；dropped = 没有去处的旧字段；
     * merged = 召唤模板 → 并掉的预备行 id → {into 并入的行, main 主行人数, bot}（玩家的模板覆盖按它改行号）；
     * origin = 编制文件路径 → 来源召唤模板键；failed = 转换出错、没有产物的源文件（factions/&lt;键&gt;、bosses/&lt;键&gt;），各自报错，不连累别的文件
     */
    public record Result(Map<String, JsonObject> files, Map<String, String> soloBots, List<String> dropped,
                         Map<String, Map<String, JsonObject>> merged, Map<String, String> origin, Set<String> failed) {}

    /** 门数键（同 SettingKey.GATES 的存档键；migrate 不依赖 world） */
    private static final String GATES = "gates";
    private static final Map<String, String> GATE = Map.of("gate.reinforce", "refill", "gate.popWave", "popWave", "gate.raid", "raid", "antiMaceGate", "antiAir");
    private static final Set<String> FACTION_KEPT = Set.of("schema", "label", "labelEn", "deployMode", "token", "abilities", "eras", "ranks", "roster", "defaultEra", "deploy", "persons");

    private LegacyArmies() {}

    /** rc.4 阵营文件没有 format 头；带 format 的是新形状（哪怕误写了 ranks），交给常规解码报错 */
    static boolean legacyFaction(JsonObject o) {
        return !o.has("format") && (o.has("ranks") || o.has("eras") || o.has("roster") || o.has("defaultEra"));
    }

    static boolean legacyBoss(JsonObject o) {
        return o.get("schema") instanceof JsonPrimitive p && p.isNumber() && p.getAsInt() == Templates.LEGACY && o.has("squads");
    }

    /** prefix = 编制引用的前缀（内置 preset:，数据包 &lt;namespace&gt;:） */
    public static Result convert(Map<String, JsonObject> factions, Map<String, JsonObject> bosses, String prefix) {
        Map<String, JsonObject> files = new LinkedHashMap<>();
        Map<String, String> solo = new LinkedHashMap<>();
        List<String> dropped = new ArrayList<>();
        Map<String, List<JsonObject>> leaders = new LinkedHashMap<>();
        Map<String, Set<Integer>> radius = new LinkedHashMap<>();
        Map<String, Map<String, JsonObject>> mergedRows = new LinkedHashMap<>();
        Map<String, String> origin = new LinkedHashMap<>();
        Set<String> failed = new LinkedHashSet<>();
        for (var b : bosses.entrySet()) {
            Map<String, JsonObject> own = new LinkedHashMap<>();
            List<String> notes = new ArrayList<>();
            Map<String, String> soloOwn = new LinkedHashMap<>();
            Map<String, JsonObject> renamed = new LinkedHashMap<>();
            JsonObject entry;
            try {
                entry = boss(b.getKey(), b.getValue(), factions, prefix, own, soloOwn, notes, renamed, radius);
            } catch (RuntimeException bad) {
                failed.add("bosses/" + b.getKey());
                dropped.add("bosses/" + b.getKey() + ".json：转换失败（" + bad + "），这个文件不加载");
                continue;
            }
            files.putAll(own);
            own.keySet().forEach(path -> origin.put(path, b.getKey()));
            solo.putAll(soloOwn);
            dropped.addAll(notes);
            if (!renamed.isEmpty()) mergedRows.put(b.getKey(), renamed);
            if (entry != null) leaders.computeIfAbsent(Legacy.text(b.getValue(), "army"), k -> new ArrayList<>()).add(entry);
        }
        for (var f : factions.entrySet()) {
            try {
                files.put("factions/" + f.getKey() + ".json", faction(f.getKey(), f.getValue(), leaders.getOrDefault(f.getKey(), List.of()), radius, dropped));
            } catch (RuntimeException bad) {
                failed.add("factions/" + f.getKey());
                dropped.add("factions/" + f.getKey() + ".json：转换失败（" + bad + "），这个文件不加载");
            }
        }
        return new Result(files, solo, dropped, mergedRows, origin, failed);
    }

    private static JsonObject faction(String key, JsonObject d, List<JsonObject> leaders, Map<String, Set<Integer>> radius, List<String> dropped) {
        String where = "factions/" + key + ".json";
        List<JsonObject> eras = new ArrayList<>();
        if (d.get("eras") instanceof JsonObject all) for (var e : all.entrySet()) eras.add(e.getValue().getAsJsonObject());
        List<String> menu = menu(d, eras);
        JsonObject army = new JsonObject();
        army.addProperty("format", 1);
        army.add("name", d.get("label"));
        if (d.has("labelEn")) army.add("nameEn", d.get("labelEn"));
        if (d.has("deployMode")) army.add("deployMode", d.get("deployMode"));
        if (d.has("token")) army.add("token", d.get("token"));
        army.add("abilities", Legacy.strings(menu));
        if (d.get("abilities") instanceof JsonArray a && a.contains(new JsonPrimitive("totemRecall"))) army.add("events", Legacy.strings(List.of("totemRecall")));
        List<String> used = new ArrayList<>();
        JsonObject portal = null, troops = null;
        JsonPrimitive tntCooldown = null;
        // 门数、号角入场取缺省时期那位领袖的（NULL：Spoke 16 座，不取 Jamato 的 18）
        List<JsonObject> byEra = new ArrayList<>(leaders);
        byEra.sort(java.util.Comparator.comparingInt(e -> e.get("_era").getAsInt()));
        for (JsonObject e : byEra) {
            boolean tnt = false;
            for (JsonElement sk : e.remove("_skills").getAsJsonArray()) {
                String id = sk instanceof JsonObject o ? Legacy.text(o, "ability") : sk.getAsString();
                if (GATE.containsKey(id) && !used.contains(GATE.get(id))) used.add(GATE.get(id));
                tnt |= Abilities.TNT_MINECART.equals(id);
            }
            JsonObject settings = e.remove("_settings").getAsJsonObject();
            if (tnt && tntCooldown == null && settings.get("abilityCooldown") instanceof JsonPrimitive cd) tntCooldown = cd;
            if (e.remove("_entrance") instanceof JsonObject in) {
                String mode = Legacy.text(in, "mode");
                if ("portal".equals(mode) && portal == null) portal = in;
                else if (!"portal".equals(mode) && !"instant".equals(mode) && troops == null) troops = in;
            }
        }
        // 有地狱门出兵（deploy.gate）的军队四项门技能全开，缺省节奏成对的写 deploy: pairs；没有的按模板实际用到的
        JsonObject gateDeploy = d.get("deploy") instanceof JsonObject dep && dep.get("gate") instanceof JsonObject g ? g : null;
        if (gateDeploy != null) used = List.of("refill", "popWave", "raid", "antiAir");
        if (!used.isEmpty()) {
            JsonObject gate = new JsonObject();
            gate.add("use", Legacy.strings(used));
            gate.addProperty("deploy", gateDeploy != null && "pairs".equals(Legacy.text(gateDeploy, "default")) ? "pairs" : "surge");
            gate.addProperty(GATES, portal != null && portal.get(GATES) instanceof JsonPrimitive g ? g.getAsInt() : 6);
            army.add("gateSkills", gate);
        }
        if (tntCooldown != null) {
            JsonObject tnt = new JsonObject();
            tnt.add("cooldown", tntCooldown);
            JsonObject params = new JsonObject();
            params.add(Abilities.TNT_MINECART, tnt);
            army.add("abilityParams", params);
        }
        List<String> kits = new ArrayList<>();
        for (JsonObject e : eras) if (e.get("leaderKits") instanceof JsonArray a)
            for (JsonElement k : a) if (!kits.contains(Legacy.kitId(k.getAsString()))) kits.add(Legacy.kitId(k.getAsString()));
        army.add("leaderKits", Legacy.strings(kits));
        Set<Integer> r = radius.getOrDefault(key, Set.of(96));
        if (r.size() > 1) dropped.add(where + " targetRadius：各领袖不同 " + r + "，取第一个");
        army.addProperty("targetRadius", r.iterator().next());
        JsonArray entries = new JsonArray();
        // 比较器只读 _era，排完再摘掉（排序中途摘会让第二次比较读到 null）
        List<JsonObject> ordered = new ArrayList<>(byEra);
        for (JsonObject e : ordered) {
            e.remove("_era");
            JsonElement m = e.remove("_menu");
            if (!new LinkedHashSet<>(m.getAsJsonArray().asList()).equals(new LinkedHashSet<>(Legacy.strings(menu).asList()))) e.add("abilities", m);
            entries.add(e);
        }
        army.add("leaders", entries);
        JsonObject deploy = d.get("deploy") instanceof JsonObject dep ? dep.deepCopy() : null;
        if (troops != null) {
            if (deploy == null) deploy = new JsonObject();
            deploy.add("troops", troops);
        }
        if (deploy != null) army.add("deploy", deploy);
        for (String k : d.keySet()) if (!FACTION_KEPT.contains(k) && !k.startsWith("_")) dropped.add(where + " " + k + "：行为参数归打法与熟练度，阵营文件不再收");
        if (d.get("ranks") instanceof JsonObject rk) for (var e : rk.entrySet())
            for (String k : e.getValue().getAsJsonObject().keySet())
                if (!Set.of("label", "naming", "iconStack", "status", "vanguard", "capLabel", "survivesToken").contains(k) && !k.startsWith("_"))
                    dropped.add(where + " ranks." + e.getKey() + "." + k + "：兵种表删除，写进对应 Bot 的打法 / 熟练度");
        if (d.has("persons")) dropped.add(where + " persons：人物改为 Bot，写进编制位置行");
        return army;
    }

    /** 一份召唤模板 → 编制文件（每队一份，写进 files）与军队 leaders 的一项（army: none 或没有阵营文件为 null） */
    private static JsonObject boss(String bossKey, JsonObject t, Map<String, JsonObject> factions, String prefix, Map<String, JsonObject> files,
                                   Map<String, String> solo, List<String> dropped, Map<String, JsonObject> renamed, Map<String, Set<Integer>> radius) {
        String army = Legacy.text(t, "army"), name = Legacy.text(t, "name");
        JsonArray squads = t.get("squads") instanceof JsonArray a ? a : new JsonArray();
        if (squads.isEmpty()) { dropped.add("bosses/" + bossKey + ".json：没有编队"); return null; }
        JsonObject faction = factions.get(army);
        JsonObject entry = null, s0 = squads.get(0).getAsJsonObject();
        String era = Legacy.text(s0, "era");
        JsonObject leadRow = null, lead = null;
        List<String> squadRefs = new ArrayList<>();
        Map<String, String> rename = new LinkedHashMap<>();
        String leadBot = null;
        for (int q = 0; q < squads.size(); q++) {
            JsonObject s = squads.get(q).getAsJsonObject();
            if (q > 0 && Legacy.text(s, "era") != null && !Legacy.text(s, "era").equals(era))
                dropped.add("bosses/" + bossKey + ".json squads[" + q + "].era：一份军队一个时期，按第一队的 " + era);
            List<JsonObject> rows = new ArrayList<>();
            for (JsonElement raw : s.getAsJsonArray("positions")) {
                JsonObject p = raw.getAsJsonObject(), v = p.getAsJsonObject("value");
                JsonObject tr = v.get("treatment") instanceof JsonObject x ? x : new JsonObject();
                if (tr.has("leader")) {
                    if (q == 0) { leadRow = p; lead = tr; }
                    else dropped.add("bosses/" + bossKey + ".json squads[" + q + "] 领袖行：一份军队只有第一队带领袖");
                    continue;
                }
                String bot = Legacy.text(v, "bot");
                String rank = Legacy.text(tr, "troop");
                if (bot == null && faction != null && rank != null && era(faction, era).get("defaults") instanceof JsonObject defaults
                        && defaults.get(rank) instanceof JsonPrimitive d) bot = d.getAsString();
                if (bot == null) { dropped.add("bosses/" + bossKey + ".json positions[" + Legacy.text(p, "id") + "]：兵种查不到 Bot"); continue; }
                JsonObject row = new JsonObject();
                row.addProperty("id", Legacy.text(p, "id"));
                row.addProperty("bot", Legacy.ref(KitIds.Type.BOT, bot));
                row.addProperty("count", v.get("count").getAsInt());
                row.addProperty("_reserve", v.get("reserve") instanceof JsonPrimitive r && r.getAsBoolean());
                if (Legacy.text(tr, "troop") != null) row.addProperty("_rank", Legacy.text(tr, "troop"));
                rows.add(row);
            }
            leadBot = leadRow == null ? null : Legacy.ref(KitIds.Type.BOT, Legacy.text(leadRow.getAsJsonObject("value"), "bot"));
            if ("none".equals(army)) {
                if (leadBot != null) {
                    solo.put(name.toLowerCase(java.util.Locale.ROOT), leadBot);
                    if (t.get("aliases") instanceof JsonArray a) for (JsonElement x : a) solo.put(x.getAsString().toLowerCase(java.util.Locale.ROOT), leadBot);
                }
                return null;
            }
            if (faction == null) { dropped.add("bosses/" + bossKey + ".json：军队 " + army + " 没有阵营文件"); return null; }
            // 主行 + 同 Bot 的预备行合成一行：count = 两行之和，field = 主行人数
            List<JsonObject> merged = new ArrayList<>();
            for (JsonObject r : rows) {
                if (r.get("_reserve").getAsBoolean()) {
                    JsonObject host = null;
                    for (JsonObject m : merged) if (m.get("bot").equals(r.get("bot")) && !m.has("_r")) { host = m; break; }
                    if (host != null) {
                        JsonObject into = new JsonObject();
                        into.addProperty("into", Legacy.text(host, "id"));
                        into.addProperty("main", host.get("field").getAsInt());
                        into.add("bot", host.get("bot"));
                        if (q == 0) rename.put(Legacy.text(r, "id"), Legacy.text(host, "id"));
                        renamed.put((q == 0 ? "" : q + "/") + Legacy.text(r, "id"), into);
                        host.addProperty("count", host.get("count").getAsInt() + r.get("count").getAsInt());
                        continue;
                    }
                    r.addProperty("field", Rows.reserveOnlyField(r.get("count").getAsInt()));
                    r.addProperty("_r", true);
                } else r.addProperty("field", r.get("count").getAsInt());
                merged.add(r);
            }
            // 行序即出兵顺序：旧 ranks.<兵种>.vanguard 的兵种行排前
            JsonObject ranks = faction.get("ranks") instanceof JsonObject x ? x : new JsonObject();
            List<JsonObject> vanguard = merged.stream().filter(r -> Legacy.text(r, "_rank") != null && ranks.get(Legacy.text(r, "_rank")) instanceof JsonObject k
                    && k.get("vanguard") instanceof JsonPrimitive vp && vp.getAsBoolean()).toList();
            List<JsonObject> ordered = new ArrayList<>(vanguard);
            for (JsonObject r : merged) if (!vanguard.contains(r)) ordered.add(r);
            JsonArray positions = new JsonArray();
            for (JsonObject r : ordered) {
                JsonObject row = new JsonObject();
                row.add("id", r.get("id"));
                row.add("bot", r.get("bot"));
                row.add("count", r.get("count"));
                if (r.get("field").getAsInt() != r.get("count").getAsInt()) row.add("field", r.get("field"));
                positions.add(row);
            }
            JsonObject squad = new JsonObject();
            squad.addProperty("format", 1);
            squad.addProperty("name", name);
            squad.add("positions", positions);
            squad.add("after", s.get("after"));
            JsonObject entrances = new JsonObject();
            if (s.get("entrances") instanceof JsonObject all)
                for (var e : all.entrySet()) if (leadRow == null || !e.getKey().equals(Legacy.text(leadRow, "id"))) entrances.add(e.getKey(), e.getValue());
            if (!entrances.isEmpty()) squad.add("entrances", entrances);
            String key = army + "/" + bossKey + (q == 0 ? "" : "_" + (q + 1));
            files.put("squads/" + key + ".json", squad);
            squadRefs.add(prefix + key);
        }

        JsonObject eraRow = era(faction, era);
        entry = new JsonObject();
        if (leadBot != null) entry.addProperty("bot", leadBot);
        else {
            entry.addProperty("bot", KitIds.PRESET + Legacy.kitId(eraRow.getAsJsonArray("leaderKits").get(0).getAsString()));
            entry.addProperty("spawnLeader", false);
        }
        entry.add("squads", Legacy.strings(squadRefs));
        // 时期兵种表里有、编制里没写的兵种（rc.4 信物兵种面板照样列出）
        List<String> extra = new ArrayList<>();
        if (eraRow.get("defaults") instanceof JsonObject defaults)
            for (var d : defaults.entrySet()) {
                String bot = Legacy.ref(KitIds.Type.BOT, d.getValue().getAsString());
                boolean listed = false;
                for (JsonObject squad : files.values())
                    for (JsonElement r : squad.getAsJsonArray("positions")) listed |= bot.equals(Legacy.text(r.getAsJsonObject(), "bot"));
                if (!listed && !extra.contains(bot)) extra.add(bot);
            }
        if (!extra.isEmpty()) entry.add("troops", Legacy.strings(extra));
        entry.addProperty("_era", eraIndex(faction, era));
        if (leadRow != null && s0.get("entrances") instanceof JsonObject all && all.get(Legacy.text(leadRow, "id")) instanceof JsonObject in) entry.add("entrance", in);
        List<String> aliases = new ArrayList<>(List.of(name));
        if (t.get("aliases") instanceof JsonArray a) for (JsonElement x : a) aliases.add(x.getAsString());
        entry.add("aliases", Legacy.strings(aliases));
        entry.add("_menu", Legacy.strings(menu(faction, List.of(eraRow))));
        if (eraRow.get("devAbilities") instanceof JsonArray dev && !dev.isEmpty()) entry.add("devAbilities", dev);
        // 召唤运行时参数（ontology §9）：入场与门数进军队文件，技能与冷却拆成门技能和 abilityParams，其余是 Bot 首领各自的（boss_defaults.json botLeaders）
        entry.add("_entrance", s0.get("entrance"));
        JsonArray skills = lead != null && lead.get("skills") instanceof JsonArray x ? x.deepCopy() : new JsonArray();
        Rows.remap(skills, rename);
        entry.add("_skills", skills);
        JsonObject settings = t.get("settings") instanceof JsonObject x ? x.deepCopy() : new JsonObject();
        radius.computeIfAbsent(army, k -> new LinkedHashSet<>()).add(settings.remove("targetRadius") instanceof JsonPrimitive r ? r.getAsInt() : 96);
        entry.add("_settings", settings);
        String who = "factions/" + army + ".json leaders[" + name + "]";
        if (lead != null && lead.get("addItems") instanceof JsonObject) dropped.add(who + " addItems：Bot 首领领 kit 补的物品归 boss_defaults.json botLeaders");
        for (String k : settings.keySet()) if (!k.equals("abilityCooldown")) dropped.add(who + " settings." + k + "：Bot 首领运行参数归 boss_defaults.json botLeaders");
        for (JsonElement sk : skills)
            if (sk instanceof JsonObject o && !GATE.containsKey(Legacy.text(o, "ability")) && o.size() > 1)
                dropped.add(who + " skills." + Legacy.text(o, "ability") + "：配方参数归 abilityParams / boss_defaults.json botLeaders");
        return entry;
    }

    /** 时期在阵营 eras 里的序号（领袖按它排，缺省时期在前）；没有为表尾 */
    private static int eraIndex(JsonObject faction, String era) {
        if (era == null) era = Legacy.text(faction, "defaultEra");
        int i = 0;
        if (faction.get("eras") instanceof JsonObject eras) for (String k : eras.keySet()) { if (k.equals(era)) return i; i++; }
        return era == null ? 0 : i;
    }

    /** 那个时期的一行（eras.&lt;时期&gt;）；时期没写取 defaultEra，再没有取第一个 */
    private static JsonObject era(JsonObject faction, String era) {
        JsonObject eras = faction.get("eras") instanceof JsonObject e ? e : new JsonObject();
        if (era == null) era = Legacy.text(faction, "defaultEra");
        if (era != null && eras.get(era) instanceof JsonObject row) return row;
        return eras.isEmpty() ? new JsonObject() : eras.getAsJsonObject(eras.keySet().iterator().next());
    }

    /** 信物可开的能力：这些时期的 features ∪ 阵营 abilities（totemRecall 归事件规则） */
    private static List<String> menu(JsonObject faction, List<JsonObject> eras) {
        List<String> out = new ArrayList<>();
        for (JsonObject e : eras) if (e.get("features") instanceof JsonArray a) for (JsonElement x : a) if (!out.contains(x.getAsString())) out.add(x.getAsString());
        if (faction.get("abilities") instanceof JsonArray a)
            for (JsonElement x : a) if (!"totemRecall".equals(x.getAsString()) && !out.contains(x.getAsString())) out.add(x.getAsString());
        return out;
    }
}
