package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.KitIds;

import java.util.List;
import java.util.Set;

/**
 * 转换器的产物是内部形状（同内置资源：nameEn、deployMode、deploy、abilityParams、信物外观……），直接加载用；
 * 写到 playerecho_migrated/ 的副本用来替换数据包文件，须是 protocols_1217 的外部形状，能被常规解码读回。
 * 外部形状没有位置的字段逐条记进 dropped
 */
public final class PackCopies {
    private static final Set<String> ABILITY_PARAMS = Set.of("cooldown", "minRange", "maxRange");
    private static final List<String> MODES = List.of("instant", "stealth", "airdrop", "portal", "horn", "withLeader");

    private PackCopies() {}

    /** path = 相对 data/&lt;ns&gt;/playerecho/ 的路径 */
    public static JsonObject external(String path, JsonObject internal, List<String> dropped) {
        if (path.startsWith("factions/")) return army(path, internal, dropped);
        if (path.startsWith("squads/")) return squad(path, internal, dropped);
        return internal;
    }

    private static JsonObject army(String path, JsonObject in, List<String> dropped) {
        JsonObject out = new JsonObject();
        out.addProperty("format", 1);
        out.add("name", in.get("name"));
        for (String k : List.of("nameEn", "deployMode", io.github.noncontextual.playerecho.world.SettingKey.DEPLOY.save))
            if (in.has(k)) dropped.add(path + " " + k + "：数据包军队没有这一项（副本里去掉）");
        if (in.get("token") instanceof JsonObject t) out.add("token", token(path, t, Legacy.text(in, "name"), dropped));
        JsonObject params = in.get("abilityParams") instanceof JsonObject p ? p : new JsonObject();
        JsonArray abilities = new JsonArray();
        if (in.get("abilities") instanceof JsonArray a)
            for (JsonElement x : a) {
                String id = x.getAsString();
                if (!(params.get(id) instanceof JsonObject own)) { abilities.add(id); continue; }
                JsonObject row = new JsonObject();
                row.addProperty("id", id);
                for (var e : own.entrySet())
                    if (ABILITY_PARAMS.contains(e.getKey())) row.add(e.getKey(), e.getValue());
                    else dropped.add(path + " abilityParams." + id + "." + e.getKey() + "：能力参数只有 cooldown / minRange / maxRange");
                abilities.add(row);
            }
        out.add("abilities", abilities);
        for (String k : List.of("events", "gateSkills", "targetRadius", "enemies")) if (in.has(k)) out.add(k, in.get(k).deepCopy());
        if (in.get("leaderKits") instanceof JsonArray kits) {
            JsonArray refs = new JsonArray();
            for (JsonElement k : kits) refs.add(kitRef(k.getAsString()));
            out.add("leaderKits", refs);
        }
        JsonArray leaders = new JsonArray();
        if (in.get("leaders") instanceof JsonArray rows)
            for (int i = 0; i < rows.size(); i++) {
                JsonObject l = rows.get(i).getAsJsonObject(), row = new JsonObject();
                for (String k : List.of("bot", "squads")) if (l.has(k)) row.add(k, l.get(k).deepCopy());
                if (l.get("aliases") instanceof JsonArray names) {
                    JsonArray kept = new JsonArray();
                    Set<String> seen = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                    for (var n : names)
                        if (seen.add(n.getAsString())) kept.add(n.getAsString());
                        else dropped.add(path + " leaders[" + i + "].aliases：" + n.getAsString() + " 与前面的别名只差大小写，数据包里算重名");
                    row.add("aliases", kept);
                }
                if (l.get("entrance") instanceof JsonObject e) row.add("entrance", entrance(path + " leaders[" + i + "].entrance", e, true, dropped));
                for (String k : l.keySet())
                    if (!Set.of("bot", "squads", "aliases", "entrance").contains(k) && !k.startsWith("_"))
                        dropped.add(path + " leaders[" + i + "]." + k + "：数据包领袖项只认 Bot、编制、入场、别名四项");
                leaders.add(row);
            }
        out.add("leaders", leaders);
        return out;
    }

    /** 内部的内置 kit id（person: / troop: / mctiers: 或不带命名空间）补 preset:；数据包 kit 与已带 preset: 的原样 */
    static String kitRef(String id) {
        if (id.startsWith(KitIds.PRESET)) return id;
        boolean builtin = id.indexOf(':') < 0 || id.startsWith(KitIds.PERSON) || id.startsWith(KitIds.TROOP) || id.startsWith(KitIds.MCTIERS);
        return builtin ? KitIds.PRESET + id : id;
    }

    private static JsonObject token(String path, JsonObject t, String armyName, List<String> dropped) {
        JsonObject out = new JsonObject(), item = new JsonObject();
        JsonObject from = t.get("item") instanceof JsonObject i ? i : new JsonObject();
        item.addProperty("id", Legacy.text(from, "id") != null ? Legacy.text(from, "id") : "minecraft:totem_of_undying");
        String name = Legacy.text(from, "name") != null ? Legacy.text(from, "name") : armyName == null ? "信物" : armyName;
        if (name.codePointCount(0, name.length()) > 50) name = name.substring(0, name.offsetByCodePoints(0, 50));
        item.addProperty("name", name.replace("§", ""));
        out.add("item", item);
        for (String k : from.keySet()) if (!Set.of("id", "name").contains(k)) dropped.add(path + " token.item." + k + "：数据包信物只写 id 与 name");
        for (String k : List.of("open", "voidOnPop", "voidOnHook", "onLeaderDeath")) if (t.has(k)) out.add(k, t.get(k).deepCopy());
        return out;
    }

    private static JsonObject squad(String path, JsonObject in, List<String> dropped) {
        JsonObject out = new JsonObject();
        for (String k : List.of("format", "name", "positions", "order", "stance", "after", "waves")) if (in.has(k)) out.add(k, in.get(k).deepCopy());
        if (in.get("entrances") instanceof JsonObject all) {
            JsonObject entrances = new JsonObject();
            for (var e : all.entrySet()) {
                if (!(e.getValue() instanceof JsonObject o) || "horn".equals(Legacy.text(o, "mode"))) {
                    dropped.add(path + " entrances." + e.getKey() + "：成员不能用号角入场（副本里去掉）");
                    continue;
                }
                entrances.add(e.getKey(), entrance(path + " entrances." + e.getKey(), o, false, dropped));
            }
            if (!entrances.isEmpty()) out.add("entrances", entrances);
        }
        return out;
    }

    private static JsonObject entrance(String where, JsonObject e, boolean leader, List<String> dropped) {
        JsonObject out = new JsonObject();
        String mode = Legacy.text(e, "mode");
        out.addProperty("mode", mode != null && MODES.contains(mode) ? mode : "instant");
        if (e.get("invisibilityTicks") instanceof JsonPrimitive p && p.isNumber()) out.add("invisibilityTicks", p);
        if (leader && e.get("front") instanceof JsonPrimitive p && p.isNumber()) out.add("front", p);
        for (String k : e.keySet())
            if (!Set.of("mode", "invisibilityTicks").contains(k) && !(leader && k.equals("front")) && !k.startsWith("_"))
                dropped.add(where + "." + k + "：数据包入场只写 mode / invisibilityTicks" + (leader ? " / front" : ""));
        return out;
    }
}
