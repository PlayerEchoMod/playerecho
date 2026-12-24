package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Ref;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.EntryStore.Table;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.kits.KitProtocol;
import io.github.noncontextual.playerecho.kits.KitProtocol.Diagnostic;
import io.github.noncontextual.playerecho.world.SettingKey;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * protocols_1217 §2–§5：数据包 factions/（军队）、squads/（编制）、generations/（生成）。decode 逐文件查字段（未知字段、类型、范围），
 * link 查引用（Bot、编制、kit、敌对军队）与 id 硬上限；通过的军队与编制换成和内置 factions/、squads/ 同形的文件，
 * 召唤计划、军队目录与补全都读这一份。rc.4 形状（ranks / eras、bosses/）由迁移层在内存里转成内置同形文件（migrated），只查引用
 */
public final class PackArmies {
    private PackArmies() {}

    public static final Table<JsonObject> FACTIONS = raw("faction", "factions"), SQUADS = raw("squad", "squads"), GENERATIONS = raw("generation", "generations");
    /** rc.4 召唤模板目录：只经迁移层读，不是协议类型 */
    public static final Table<JsonObject> BOSSES = raw("boss", "bosses");
    public static final List<Table<?>> TABLES = List.of(FACTIONS, SQUADS, GENERATIONS);

    public static final int MAX_MEMBERS = 700, MAX_SQUADS = 27;
    /** 召唤计划里领袖那一行的 id（FactionTemplateLoader.LEAD）：编制行不能用 */
    static final String LEAD = "lead";
    static final List<String> GATE_SKILLS = List.of("refill", "popWave", "raid", "antiAir");
    /** 门技能 → 召唤计划的配方 id（Abilities 配方表） */
    static final List<String> EVENTS = List.of("totemRecall");
    static final List<String> DIFFICULTIES = List.of("recruit", "veteran", "elite", "ace", "perfect", "hacker");
    /** 运行时军队 id 前缀（FactionDefs 的个人军 dev:、从属军 sub:、独立 Bot bot:）：数据包军队不能用这几个 namespace */
    static final Set<String> RUNTIME_NS = Set.of("dev", "sub", "bot");
    /** gateSkills 与运行时入场字段同名（BossSummons 按 SettingKey 读） */
    private static final String GATES = SettingKey.GATES.save, DEPLOY = SettingKey.DEPLOY.save;
    private static final Pattern KEY = Pattern.compile("[a-z0-9_][a-z0-9_.-]{0,63}");
    private static final Set<String> ABILITY_PARAMS = Set.of("cooldown", "minRange", "maxRange");

    private static Table<JsonObject> raw(String type, String key) {
        return new Table<>(type, key, JsonObject::deepCopy, JsonObject::deepCopy);
    }

    /** 链接时查别的对象：bot = 内置或本轮数据包的 Bot（没有为 null）；listed = 本轮有这个文件（自身报错的不再重复报） */
    interface Lookup {
        BotEntries.Bot bot(String ref);
        boolean listed(Table<?> t, String ref);
        /** 编制文件（内置 preset:&lt;军队&gt;/&lt;名字&gt; 或本轮数据包）；没有为 null */
        JsonObject squad(String ref);
        boolean kit(String ref);
        /** 敌对表引用的军队：内置 preset:&lt;id&gt; 或本轮数据包军队 */
        boolean army(String ref);
        NameRules.Rule rule(String ref);
    }

    // ---------------- 解码（单文件） ----------------

    /** root 含 format；返回内部同形文件。migrated = 迁移层的产物，只查最少的字段 */
    static JsonObject decode(Table<?> t, String ref, JsonObject root, boolean migrated) {
        if (t == FACTIONS) {
            int colon = ref.indexOf(':');
            if (RUNTIME_NS.contains(ref.substring(0, colon)))
                throw new Diagnostic("SCOPE", "$", "军队的 namespace 不能是 " + String.join("、", new java.util.TreeSet<>(RUNTIME_NS)) + "（运行时军队 id 前缀）：" + ref);
        }
        if (migrated) return root.deepCopy();
        KitProtocol.checkHeader(root);
        if (t == SQUADS) return squad(root);
        if (t == FACTIONS) return faction(root);
        if (t == GENERATIONS) return generation(root);
        throw new IllegalArgumentException(t.key());
    }

    private static JsonObject squad(JsonObject in) {
        only(in, "$", "format", "name", "positions", "order", "stance", "after", "entrances", "waves");
        JsonObject out = new JsonObject();
        out.addProperty("format", 1);
        out.add("name", in.get("name"));
        List<String> ids = new ArrayList<>();
        JsonArray rows = rows(array(in, "positions", "$.positions", true), "$.positions", ids, 1);
        out.add("positions", rows);
        if (in.has("order")) out.add("order", order(object(in, "order", "$.order"), "$.order"));
        out.addProperty("stance", word(in, "stance", "$.stance", List.of("active", "passive", "ceasefire"), "active"));
        out.addProperty("after", word(in, "after", "$.after", List.of("follow", "attack"), "follow"));
        if (in.has("entrances")) {
            JsonObject entrances = new JsonObject();
            for (var e : object(in, "entrances", "$.entrances").entrySet()) {
                String path = "$.entrances" + key(e.getKey());
                if (!ids.contains(e.getKey())) throw new Diagnostic("REF", path, "本编制没有位置 " + e.getKey());
                entrances.add(e.getKey(), entrance(e.getValue(), path, false));
            }
            if (!entrances.isEmpty()) out.add("entrances", entrances);
        }
        if (in.has("waves")) {
            JsonArray waves = array(in, "waves", "$.waves", true);
            for (int i = 0; i < waves.size(); i++) {
                String path = "$.waves[" + i + "]";
                if (!(waves.get(i) instanceof JsonObject wave) || wave.isEmpty()) throw new Diagnostic("TYPE", path, "须为对象：位置 → 人数或 \"all\"");
                for (var e : wave.entrySet()) {
                    if (!ids.contains(e.getKey())) throw new Diagnostic("REF", path + key(e.getKey()), "本编制没有位置 " + e.getKey());
                    if (!(e.getValue() instanceof JsonPrimitive p && p.isString() && "all".equals(p.getAsString()))) integer(wave, e.getKey(), path + key(e.getKey()), 1, 700, null);
                }
            }
            out.add("waves", waves.deepCopy());
        }
        return out;
    }

    private static JsonObject faction(JsonObject in) {
        only(in, "$", "format", "name", "token", "abilities", "events", "gateSkills", "leaderKits", "leaders", "targetRadius", "enemies");
        JsonObject out = new JsonObject();
        out.addProperty("format", 1);
        out.add("name", in.get("name"));
        if (in.has("token")) out.add("token", token(object(in, "token", "$.token")));
        List<String> menu = new ArrayList<>();
        JsonObject params = new JsonObject();
        JsonArray abilities = array(in, "abilities", "$.abilities", false);
        for (int i = 0; abilities != null && i < abilities.size(); i++) {
            String path = "$.abilities[" + i + "]";
            String id;
            if (abilities.get(i) instanceof JsonObject o) {
                id = string(o, "id", path + ".id", true);
                for (var p : o.entrySet()) {
                    if (p.getKey().equals("id")) continue;
                    if (!ABILITY_PARAMS.contains(p.getKey())) throw new Diagnostic("KEY", path + "." + p.getKey(), "能力参数只有 " + String.join("、", new java.util.TreeSet<>(ABILITY_PARAMS)));
                    number(p.getValue(), path + "." + p.getKey(), 0, 1_000_000);
                }
                JsonObject copy = o.deepCopy();
                copy.remove("id");
                params.add(id, copy);
            } else id = text(abilities.get(i), path);
            if (!abilityIds().contains(id)) throw new Diagnostic("KEY", path, "未知能力 " + id);
            if (menu.contains(id)) throw new Diagnostic("UNIQUE", path, "能力 " + id + " 写了两次");
            menu.add(id);
        }
        out.add("abilities", strings(menu));
        if (!params.isEmpty()) out.add("abilityParams", params);
        out.add("events", strings(words(in, "events", "$.events", EVENTS)));
        JsonObject gate = null;
        if (in.has("gateSkills")) {
            JsonObject g = object(in, "gateSkills", "$.gateSkills");
            only(g, "$.gateSkills", "use", DEPLOY, GATES);
            gate = new JsonObject();
            List<String> use = words(g, "use", "$.gateSkills.use", GATE_SKILLS);
            if (!use.isEmpty() && !menu.contains(Abilities.NETHER_GATE))
                throw new Diagnostic("REQUIRED", "$.gateSkills.use", "门技能要 abilities 含 " + Abilities.NETHER_GATE);
            gate.add("use", strings(use));
            gate.addProperty(DEPLOY, word(g, DEPLOY, "$.gateSkills.deploy", List.of("surge", "pairs"), "surge"));
            gate.addProperty(GATES, integer(g, GATES, "$.gateSkills.gates", 1, 128, 6));
            out.add("gateSkills", gate);
        }
        JsonArray kits = array(in, "leaderKits", "$.leaderKits", false);
        List<String> leaderKits = new ArrayList<>();
        for (int i = 0; kits != null && i < kits.size(); i++) {
            String path = "$.leaderKits[" + i + "]";
            String ref = KitProtocol.decodeRef(kits.get(i), path, true);
            if (leaderKits.contains(ref)) throw new Diagnostic("UNIQUE", path, "kit " + ref + " 写了两次");
            leaderKits.add(ref);
        }
        out.add("leaderKits", strings(leaderKits));
        out.addProperty("targetRadius", integer(in, "targetRadius", "$.targetRadius", 16, 512, 96));
        if (in.has("enemies")) out.add("enemies", enemies(object(in, "enemies", "$.enemies")));
        JsonArray leaders = new JsonArray();
        JsonArray rows = array(in, "leaders", "$.leaders", false);
        for (int i = 0; rows != null && i < rows.size(); i++) {
            String path = "$.leaders[" + i + "]";
            if (!(rows.get(i) instanceof JsonObject l)) throw new Diagnostic("TYPE", path, "领袖项须为对象");
            only(l, path, "bot", "squads", "entrance", "aliases");
            JsonObject row = new JsonObject();
            row.addProperty("bot", KitProtocol.decodeRef(required(l, "bot", path + ".bot"), path + ".bot", true));
            JsonArray squads = array(l, "squads", path + ".squads", true);
            if (squads.isEmpty()) throw new Diagnostic("REQUIRED", path + ".squads", "至少带一个编制");
            List<String> refs = new ArrayList<>();
            for (int k = 0; k < squads.size(); k++) {
                String ref = KitProtocol.decodeRef(squads.get(k), path + ".squads[" + k + "]", true);
                if (refs.contains(ref)) throw new Diagnostic("UNIQUE", path + ".squads[" + k + "]", "编制 " + ref + " 写了两次");
                refs.add(ref);
            }
            row.add("squads", strings(refs));
            if (l.has("entrance")) row.add("entrance", entrance(l.get("entrance"), path + ".entrance", true));
            if (l.has("aliases")) {
                List<String> aliases = new ArrayList<>();
                JsonArray a = array(l, "aliases", path + ".aliases", true);
                for (int k = 0; k < a.size(); k++) {
                    String alias = text(a.get(k), path + ".aliases[" + k + "]");
                    if (!io.github.noncontextual.playerecho.kits.PlayerNames.encodable(alias))
                        throw new Diagnostic("FIELD", path + ".aliases[" + k + "]", "别名只收命令能打出的名字（字母、数字、下划线，1–16 位）：" + alias);
                    if (aliases.stream().anyMatch(alias::equalsIgnoreCase)) throw new Diagnostic("UNIQUE", path + ".aliases[" + k + "]", "别名 " + alias + " 写了两次");
                    aliases.add(alias);
                }
                if (aliases.isEmpty()) throw new Diagnostic("REQUIRED", path + ".aliases", "写了 aliases 就至少一项");
                row.add("aliases", strings(aliases));
            }
            leaders.add(row);
        }
        out.add("leaders", leaders);
        return out;
    }

    private static JsonObject generation(JsonObject in) {
        only(in, "$", "format", "name", "positions", "squads", "playerecho:");
        JsonObject out = new JsonObject();
        out.addProperty("format", 1);
        out.add("name", in.get("name"));
        JsonArray positions = array(in, "positions", "$.positions", false);
        out.add("positions", positions == null ? new JsonArray() : rows(positions, "$.positions", new ArrayList<>(), 0));
        List<String> squads = new ArrayList<>();
        JsonArray s = array(in, "squads", "$.squads", false);
        for (int i = 0; s != null && i < s.size(); i++) {
            String ref = KitProtocol.decodeRef(s.get(i), "$.squads[" + i + "]", true);
            if (squads.contains(ref)) throw new Diagnostic("UNIQUE", "$.squads[" + i + "]", "编制 " + ref + " 写了两次");
            squads.add(ref);
        }
        out.add("squads", strings(squads));
        if (in.has("playerecho:")) {
            String path = "$[\"playerecho:\"]";
            JsonObject brain = object(in, "playerecho:", path);
            only(brain, path, "difficulty");
            if (brain.has("difficulty")) {
                String d = text(brain.get("difficulty"), path + ".difficulty");
                if (!DIFFICULTIES.contains(d)) throw new Diagnostic("KEY", path + ".difficulty", "未知难度 " + d);
                out.addProperty("difficulty", d);
            }
        }
        return out;
    }

    /** 位置行（protocols_1217 §2）；count = 0 的行校验后不进内部文件（停用、保留行） */
    private static JsonArray rows(JsonArray in, String path, List<String> ids, int minRows) {
        if (in.size() < minRows || in.size() > MAX_MEMBERS) throw new Diagnostic("RANGE", path, "位置行须 " + minRows + "–" + MAX_MEMBERS + " 行，收到 " + in.size());
        JsonArray out = new JsonArray();
        int total = 0;
        for (int i = 0; i < in.size(); i++) {
            String at = path + "[" + i + "]";
            if (!(in.get(i) instanceof JsonObject row)) throw new Diagnostic("TYPE", at, "位置行须为对象");
            only(row, at, "id", "bot", "count", "field", "staged");
            String id = string(row, "id", at + ".id", true);
            if (!KEY.matcher(id).matches()) throw new Diagnostic("KEY", at + ".id", "行号须为小写键 [a-z0-9_][a-z0-9_.-]{0,63}：" + id);
            if (LEAD.equals(id)) throw new Diagnostic("KEY", at + ".id", "lead 留给领袖行");
            if (ids.contains(id)) throw new Diagnostic("UNIQUE", at + ".id", "行号 " + id + " 重复");
            ids.add(id);
            if (!row.has("bot")) throw new Diagnostic("REQUIRED", at + ".bot", "每行必须指定 Bot");
            String bot = KitProtocol.decodeRef(row.get("bot"), at + ".bot", true);
            int count = integer(row, "count", at + ".count", 0, MAX_MEMBERS, null);
            int field = integer(row, "field", at + ".field", 0, MAX_MEMBERS, count);
            if (field > count) throw new Diagnostic("RANGE", at + ".field", "维持在场 " + field + " 大于总数 count " + count);
            Integer staged = row.has("staged") ? integer(row, "staged", at + ".staged", 0, MAX_MEMBERS, null) : null;
            if (staged != null && staged > count) throw new Diagnostic("RANGE", at + ".staged", "维持待命 " + staged + " 大于总数 count " + count);
            total += count;
            if (count == 0) continue;
            JsonObject r = new JsonObject();
            r.addProperty("id", id);
            r.addProperty("bot", bot);
            r.addProperty("count", count);
            if (field != count) r.addProperty("field", field);
            if (staged != null) r.addProperty("staged", staged);
            out.add(r);
        }
        if (total > MAX_MEMBERS || minRows > 0 && total < 1) throw new Diagnostic("RANGE", path, "count 合计须 " + minRows + "–" + MAX_MEMBERS + "，收到 " + total);
        return out;
    }

    /** 入场对象（1214 §6.1，1217 删 deploy）：leader = 领袖自己的入场（可写 front，不能随首领）；编制行不能用号角 */
    private static JsonObject entrance(JsonElement e, String path, boolean leader) {
        if (!(e instanceof JsonObject o)) throw new Diagnostic("TYPE", path, "入场须为对象");
        if (leader) only(o, path, "mode", "invisibilityTicks", "front");
        else only(o, path, "mode", "invisibilityTicks");
        String mode = word(o, "mode", path + ".mode", List.of("instant", "stealth", "airdrop", "portal", "horn", "withLeader"), null);
        if (leader && mode.equals("withLeader")) throw new Diagnostic("CYCLE", path + ".mode", "首领不能随自己入场");
        if (!leader && mode.equals("horn")) throw new Diagnostic("LEADER", path + ".mode", "horn 只给领袖行");
        JsonObject out = new JsonObject();
        out.addProperty("mode", mode);
        if (o.has("invisibilityTicks")) out.addProperty("invisibilityTicks", integer(o, "invisibilityTicks", path + ".invisibilityTicks", 0, 12000, null));
        if (o.has("front")) out.addProperty("front", number(o.get("front"), path + ".front", 1, 64));
        return out;
    }

    private static JsonObject order(JsonObject o, String path) {
        String type = word(o, "type", path + ".type", List.of("follow", "stand", "hold", "free", "patrol"), null);
        switch (type) {
            case "hold", "free" -> {
                only(o, path, "type", "dest", "radius");
                radius(o, path, 1);
                point(object(o, "dest", path + ".dest"), path + ".dest", null);
            }
            case "patrol" -> {
                only(o, path, "type", "route", "radius");
                radius(o, path, 1);
                JsonObject route = object(o, "route", path + ".route");
                only(route, path + ".route", "world", "loop", "pts");
                String world = string(route, "world", path + ".route.world", true);
                bool(route, "loop", path + ".route.loop");
                JsonArray pts = array(route, "pts", path + ".route.pts", true);
                if (pts.size() < 2 || pts.size() > 32) throw new Diagnostic("RANGE", path + ".route.pts", "路线须 2–32 点");
                double[] last = null;
                for (int i = 0; i < pts.size(); i++) {
                    String at = path + ".route.pts[" + i + "]";
                    if (!(pts.get(i) instanceof JsonObject p)) throw new Diagnostic("TYPE", at, "路点须为对象");
                    double[] xyz = point(p, at, world);
                    if (last != null && Math.hypot(Math.hypot(xyz[0] - last[0], xyz[1] - last[1]), xyz[2] - last[2]) > 256)
                        throw new Diagnostic("RANGE", at, "相邻路点相距超过 256 格");
                    last = xyz;
                }
            }
            case "follow" -> {
                only(o, path, "type", "radius");
                radius(o, path, OrderCommands.MIN_FOLLOW_RADIUS);
            }
            default -> only(o, path, "type");
        }
        return o.deepCopy();
    }

    private static void radius(JsonObject o, String path, int min) {
        if (o.has("radius")) integer(o, "radius", path + ".radius", min, OrderCommands.MAX_RADIUS, null);
    }

    private static double[] point(JsonObject p, String path, String world) {
        only(p, path, "world", "x", "y", "z", "yaw");
        String w = string(p, "world", path + ".world", true);
        if (Identifier.tryParse(w) == null) throw new Diagnostic("WORLD", path + ".world", "不是维度 ID：" + w);
        if (world != null && !world.equals(w)) throw new Diagnostic("WORLD", path + ".world", "路点与路线不在同一维度");
        double x = number(required(p, "x", path + ".x"), path + ".x", -30_000_000, 30_000_000);
        double y = number(required(p, "y", path + ".y"), path + ".y", -2048, 2048);
        double z = number(required(p, "z", path + ".z"), path + ".z", -30_000_000, 30_000_000);
        if (p.has("yaw")) number(p.get("yaw"), path + ".yaw", -1e9, 1e9);
        return new double[]{x, y, z};
    }

    private static JsonObject token(JsonObject t) {
        only(t, "$.token", "item", "open", "voidOnPop", "voidOnHook", "onLeaderDeath");
        JsonObject item = object(t, "item", "$.token.item");
        only(item, "$.token.item", "id", "name");
        String id = string(item, "id", "$.token.item.id", true);
        try {
            SharePack.checkIcon(id);
        } catch (IllegalArgumentException bad) {
            throw new Diagnostic("ITEM", "$.token.item.id", "不是可用的物品 ID：" + id);
        }
        String name = string(item, "name", "$.token.item.name", true);
        if (name.codePointCount(0, name.length()) > 50 || name.indexOf('§') >= 0 || name.chars().anyMatch(Character::isISOControl))
            throw new Diagnostic("FIELD", "$.token.item.name", "信物名须 1–50 字且不含控制字符或 §");
        JsonObject out = new JsonObject();
        out.add("item", item.deepCopy());
        out.addProperty("open", word(t, "open", "$.token.open", List.of("use", "sneakUse"), "use"));
        bool(t, "voidOnPop", "$.token.voidOnPop");
        out.addProperty("voidOnPop", io.github.noncontextual.playerecho.brain.data.JsonReq.boolOr(t, "voidOnPop", false));
        bool(t, "voidOnHook", "$.token.voidOnHook");
        out.addProperty("voidOnHook", io.github.noncontextual.playerecho.brain.data.JsonReq.boolOr(t, "voidOnHook", false));
        out.addProperty("onLeaderDeath", word(t, "onLeaderDeath", "$.token.onLeaderDeath", List.of("drop", "vanish"), "drop"));
        return out;
    }

    private static JsonObject enemies(JsonObject e) {
        only(e, "$.enemies", "teams", "mobs", "factions");
        JsonObject out = new JsonObject();
        List<String> teams = new ArrayList<>();
        JsonArray a = array(e, "teams", "$.enemies.teams", false);
        for (int i = 0; a != null && i < a.size(); i++) {
            String at = "$.enemies.teams[" + i + "]", team = text(a.get(i), at);
            if (team.equals("sr_army") || team.startsWith("sr_army_")) throw new Diagnostic("KEY", at, "sr_army 与 sr_army_ 前缀留给军队自己的队伍");
            if (teams.contains(team)) throw new Diagnostic("UNIQUE", at, "队伍 " + team + " 写了两次");
            teams.add(team);
        }
        List<String> mobs = new ArrayList<>();
        a = array(e, "mobs", "$.enemies.mobs", false);
        for (int i = 0; a != null && i < a.size(); i++) {
            String at = "$.enemies.mobs[" + i + "]", mob = text(a.get(i), at);
            Identifier key = Identifier.tryParse(mob);
            if (key == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(key) || mob.equals("minecraft:player"))
                throw new Diagnostic("KEY", at, "不是生物类型 ID：" + mob);
            if (mobs.contains(mob)) throw new Diagnostic("UNIQUE", at, "生物 " + mob + " 写了两次");
            mobs.add(mob);
        }
        List<String> factions = new ArrayList<>();
        a = array(e, "factions", "$.enemies.factions", false);
        for (int i = 0; a != null && i < a.size(); i++) {
            String at = "$.enemies.factions[" + i + "]", ref = KitProtocol.decodeRef(a.get(i), at, true);
            if (factions.contains(ref)) throw new Diagnostic("UNIQUE", at, "军队 " + ref + " 写了两次");
            factions.add(ref);
        }
        out.add("teams", strings(teams));
        out.add("mobs", strings(mobs));
        out.add("factions", strings(factions));
        return out;
    }

    /** 能力登记表（Abilities）与军队级开关（LeaderCommands.ABILITY_KEYS） */
    static Set<String> abilityIds() {
        Set<String> out = new LinkedHashSet<>();
        for (var a : Abilities.all()) out.add(a.id());
        out.addAll(LeaderCommands.ABILITY_KEYS);
        return out;
    }

    // ---------------- 链接（跨文件） ----------------

    /** 查引用与 id 硬上限；军队没写 aliases 的领袖补上 Bot 昵称。返回链接后的文件（可能就是 json） */
    static JsonObject link(Table<?> t, String ref, JsonObject json, boolean migrated, Lookup lookup) {
        if (t == SQUADS) {
            positions(json.getAsJsonArray("positions"), "$.positions", lookup, migrated);
            return json;
        }
        if (t == GENERATIONS) {
            positions(json.getAsJsonArray("positions"), "$.positions", lookup, false);
            boolean scattered = !json.getAsJsonArray("positions").isEmpty();
            int total = 0;
            for (JsonElement r : json.getAsJsonArray("positions")) total += r.getAsJsonObject().get("count").getAsInt();
            JsonArray squads = json.getAsJsonArray("squads");
            for (int i = 0; i < squads.size(); i++) {
                String s = squads.get(i).getAsString(), at = "$.squads[" + i + "]";
                JsonObject squad = squad(s, at, lookup);
                if (squad == null) continue;
                for (JsonElement r : squad.getAsJsonArray("positions")) total += r.getAsJsonObject().get("count").getAsInt();
                if (total > MAX_MEMBERS) throw new Diagnostic("CAP", at, "展开后共 " + total + " 名，最多 " + MAX_MEMBERS + " 名");
            }
            if (squads.size() + (scattered ? 1 : 0) > MAX_SQUADS) throw new Diagnostic("CAP", "$.squads", "展开后最多 " + MAX_SQUADS + " 队");
            if (total < 1) throw new Diagnostic("RANGE", "$", "展开后至少 1 名");
            return json;
        }
        if (t != FACTIONS) return json;
        JsonObject out = json.deepCopy();
        JsonArray leaders = out.getAsJsonArray("leaders");
        for (int i = 0; leaders != null && i < leaders.size(); i++) {
            String path = "$.leaders[" + i + "]";
            JsonObject l = leaders.get(i).getAsJsonObject();
            String bot = l.has("bot") ? l.get("bot").getAsString() : null;
            BotEntries.Bot def = bot == null ? null : bot(bot, path + ".bot", lookup);
            JsonArray squads = l.getAsJsonArray("squads");
            for (int k = 0; squads != null && k < squads.size(); k++) squad(squads.get(k).getAsString(), path + ".squads[" + k + "]", lookup);
            if (!l.has("aliases")) {
                if (def == null) continue;
                if (def.nick() == null) throw new Diagnostic("REQUIRED", path + ".aliases", "领袖 Bot " + bot + " 没有固定昵称，须写 aliases");
                l.add("aliases", strings(List.of(def.nick())));
            }
        }
        if (migrated) return out;
        JsonArray kits = out.getAsJsonArray("leaderKits");
        for (int i = 0; i < kits.size(); i++) {
            String k = kits.get(i).getAsString();
            KitProtocol.checkKitRef(k, true, false);
            if (!lookup.kit(k)) throw new Diagnostic("REF", "$.leaderKits[" + i + "]", "找不到 kit " + k);
        }
        if (out.get("enemies") instanceof JsonObject e) {
            JsonArray f = e.getAsJsonArray("factions");
            for (int i = 0; i < f.size(); i++) {
                String target = f.get(i).getAsString();
                if (!lookup.army(target) && !lookup.listed(FACTIONS, target))
                    throw new Diagnostic("REF", "$.enemies.factions[" + i + "]", "找不到军队 " + target);
            }
        }
        return out;
    }

    private static JsonObject squad(String ref, String path, Lookup lookup) {
        JsonObject s = lookup.squad(ref);
        if (s == null && !lookup.listed(SQUADS, ref)) throw new Diagnostic(lookup.bot(ref) != null ? "TYPE" : "REF", path,
                lookup.bot(ref) != null ? ref + " 是 Bot，此处需要编制" : "找不到编制 " + ref);
        return s;
    }

    private static BotEntries.Bot bot(String ref, String path, Lookup lookup) {
        BotEntries.Bot def = lookup.bot(ref);
        if (def == null && !lookup.listed(EntryStore.BOTS, ref)) throw new Diagnostic("REF", path, "找不到 Bot " + ref);
        return def;
    }

    private static void positions(JsonArray rows, String path, Lookup lookup, boolean migrated) {
        for (int i = 0; i < rows.size(); i++) {
            JsonObject row = rows.get(i).getAsJsonObject();
            String at = path + "[" + i + "]";
            String ref = row.get("bot").getAsString();
            BotEntries.Bot def = bot(ref, at + ".bot", lookup);
            if (def == null || migrated) continue;
            int cap = cap(def, lookup);
            int count = row.get("count").getAsInt();
            if (count > cap) throw new Diagnostic("UNIQUE", at + ".count",
                    (def.nick() != null ? "固定名 Bot " + ref + " 一行最多 1 名" : "Bot " + ref + " 的起名规则只能起 " + cap + " 个不重名的名字") + "，收到 " + count);
        }
    }

    /** id 硬上限（protocols_1217 §2）：固定昵称 1；起名规则 = 它能起的不重名名字数（NameRules.capacity，字母 26）；count 另受 700 封顶 */
    static int cap(BotEntries.Bot def, Lookup lookup) {
        if (def.nick() != null) return 1;
        NameRules.Rule rule = lookup.rule(Ref.id(def.namingRef()));
        return rule == null ? Integer.MAX_VALUE : (int) Math.min(Integer.MAX_VALUE, NameRules.capacity(rule));
    }

    /**
     * 领袖别名全服不重复（不分大小写）：与内置召唤名、独立 Bot 召唤名（taken）及本轮其他军队比；按文件顺序先到先得。
     * 返回 ref → 诊断（冲突的军队）
     */
    static Map<String, Diagnostic> aliases(Map<String, JsonObject> armies, Set<String> taken) {
        Map<String, Diagnostic> out = new LinkedHashMap<>();
        Map<String, String> seen = new LinkedHashMap<>();
        for (String t : taken) seen.put(t.toLowerCase(Locale.ROOT), "内置");
        for (var a : armies.entrySet()) {
            JsonArray leaders = a.getValue().getAsJsonArray("leaders");
            Map<String, String> mine = new LinkedHashMap<>();
            Diagnostic bad = null;
            for (int i = 0; leaders != null && i < leaders.size() && bad == null; i++) {
                JsonArray aliases = leaders.get(i).getAsJsonObject().getAsJsonArray("aliases");
                Set<String> own = new java.util.HashSet<>();
                for (int k = 0; aliases != null && k < aliases.size(); k++) {
                    String key = aliases.get(k).getAsString().toLowerCase(Locale.ROOT);
                    if (!own.add(key)) continue; // 同一领袖的大小写变体
                    String owner = seen.getOrDefault(key, mine.get(key));
                    if (owner != null) {
                        bad = new Diagnostic("UNIQUE", "$.leaders[" + i + "].aliases[" + k + "]", "别名 " + aliases.get(k).getAsString() + " 已被" + ("内置".equals(owner) ? "内置召唤" : " " + owner) + "使用");
                        break;
                    }
                    mine.put(key, a.getKey());
                }
            }
            if (bad != null) out.put(a.getKey(), bad);
            else seen.putAll(mine);
        }
        return out;
    }

    // ---------------- 生成编制（/pecho bot squad） ----------------

    /** 单独生成一个编制：每行按 count 生成这么多名独立 Bot（剩余数、维持数不生效，protocols_1217 §4） */
    public record Spawn(String name, String bot) {}

    /**
     * 编制 ref 展开成逐名生成单：固定昵称的 Bot 用昵称，起名规则的按规则起名并避开 taken 与本批已起的；
     * 编制不存在、Bot 读不出、名字被占或起不出名字时返回 problem
     */
    public record Plan(List<Spawn> spawns, String problem) {}

    public static Plan plan(String squadRef, Players.Entries entries, java.util.function.Predicate<String> taken, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        JsonObject squad = io.github.noncontextual.playerecho.kits.FactionDefs.squadFile(squadRef);
        if (squad == null) return new Plan(List.of(), "没有这个编制：" + squadRef);
        return plan(squad.getAsJsonArray("positions"), entries, taken, rng);
    }

    /** 一种 Bot 生成 n 名（主面板 Bot 页的分层生成） */
    public static Plan planBot(String botRef, int n, Players.Entries entries, java.util.function.Predicate<String> taken, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        JsonObject row = new JsonObject();
        row.addProperty("bot", botRef);
        row.addProperty("count", n);
        com.google.gson.JsonArray rows = new com.google.gson.JsonArray();
        rows.add(row);
        return plan(rows, entries, taken, rng);
    }

    private static Plan plan(com.google.gson.JsonArray positions, Players.Entries entries, java.util.function.Predicate<String> taken, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        List<Spawn> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        java.util.function.Predicate<String> no = n -> taken.test(n) || used.contains(n.toLowerCase(Locale.ROOT));
        for (JsonElement raw : positions) {
            JsonObject row = raw.getAsJsonObject();
            String ref = row.get("bot").getAsString();
            int count = row.get("count").getAsInt();
            BotEntries.Bot def = entries.bot(ref);
            if (def == null) return new Plan(List.of(), "没有这个 Bot：" + ref);
            for (int i = 0; i < count; i++) {
                String name;
                if (def.nick() != null) name = def.nick();
                else {
                    NameRules.Rule rule = entries.rule(Ref.id(def.namingRef()));
                    if (rule == null) return new Plan(List.of(), "没有这个起名规则：" + Ref.id(def.namingRef()));
                    name = NameRules.fresh(no, rule, rng);
                }
                if (name == null) return new Plan(List.of(), "Bot " + ref + " 的起名规则没有可用的名字了");
                if (no.test(name)) return new Plan(List.of(), "名字 " + name + " 已被占用（Bot " + ref + "）");
                used.add(name.toLowerCase(Locale.ROOT));
                out.add(new Spawn(name, ref));
            }
        }
        return new Plan(List.copyOf(out), out.size() > MAX_MEMBERS ? "编制超过 " + MAX_MEMBERS + " 名" : null);
    }

    /** 补全与目录：内置军队领袖带的编制（preset:），加已发布的数据包编制 */
    public static List<String> squadRefs() {
        Set<String> out = new LinkedHashSet<>();
        var registry = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        for (String army : registry.factionIds())
            for (String id : io.github.noncontextual.playerecho.kits.FactionDefs.leaderIds(army))
                out.addAll(io.github.noncontextual.playerecho.kits.FactionDefs.leader(army, id).squads());
        out.addAll(io.github.noncontextual.playerecho.brain.data.ContentRegistry.packSquadIds());
        return List.copyOf(out);
    }

    // ---------------- 读字段 ----------------

    private static void only(JsonObject o, String path, String... keys) {
        Set<String> allowed = Set.of(keys);
        for (var e : o.entrySet()) {
            if (!allowed.contains(e.getKey())) throw new Diagnostic("UNKNOWN", path + key(e.getKey()), "未知字段 " + e.getKey());
            if (e.getValue().isJsonNull()) throw new Diagnostic("FIELD", path + key(e.getKey()), e.getKey() + " 不可为 null");
        }
    }

    /** 键路径的一段：普通键 .k，含点、冒号等特殊字符的用 ["k"] */
    private static String key(String k) {
        return k.matches("[A-Za-z_]\\w*") ? "." + k : "[" + new JsonPrimitive(k) + "]";
    }

    private static JsonElement required(JsonObject o, String key, String path) {
        JsonElement e = o.get(key);
        if (e == null) throw new Diagnostic("REQUIRED", path, "缺少 " + key);
        return e;
    }

    private static String text(JsonElement e, String path) {
        if (!(e instanceof JsonPrimitive p) || !p.isString() || p.getAsString().isBlank()) throw new Diagnostic("TYPE", path, "须为非空字符串");
        return p.getAsString();
    }

    private static String string(JsonObject o, String key, String path, boolean req) {
        if (!o.has(key)) {
            if (req) throw new Diagnostic("REQUIRED", path, "缺少 " + key);
            return null;
        }
        return text(o.get(key), path);
    }

    private static String word(JsonObject o, String key, String path, List<String> allowed, String def) {
        if (!o.has(key)) {
            if (def == null) throw new Diagnostic("REQUIRED", path, "缺少 " + key);
            return def;
        }
        String v = text(o.get(key), path);
        if (!allowed.contains(v)) throw new Diagnostic("KEY", path, "只收 " + String.join("、", allowed) + "，收到 " + v);
        return v;
    }

    private static List<String> words(JsonObject o, String key, String path, List<String> allowed) {
        JsonArray a = array(o, key, path, false);
        List<String> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.size(); i++) {
            String v = text(a.get(i), path + "[" + i + "]");
            if (!allowed.contains(v)) throw new Diagnostic("KEY", path + "[" + i + "]", "只收 " + String.join("、", allowed) + "，收到 " + v);
            if (out.contains(v)) throw new Diagnostic("UNIQUE", path + "[" + i + "]", v + " 写了两次");
            out.add(v);
        }
        return out;
    }

    /** 有这个键就必须是布尔；读值用 JsonReq.boolOr */
    private static void bool(JsonObject o, String key, String path) {
        if (o.has(key) && !(o.get(key) instanceof JsonPrimitive p && p.isBoolean())) throw new Diagnostic("TYPE", path, "须为 true 或 false");
    }

    private static int integer(JsonObject o, String key, String path, int lo, int hi, Integer def) {
        if (!o.has(key)) {
            if (def == null) throw new Diagnostic("REQUIRED", path, "缺少 " + key);
            return def;
        }
        double v = number(o.get(key), path, Integer.MIN_VALUE, Integer.MAX_VALUE);
        if (v != Math.rint(v)) throw new Diagnostic("TYPE", path, "须为整数");
        if (v < lo || v > hi) throw new Diagnostic("RANGE", path, "须在 " + lo + "–" + hi + "，收到 " + (long) v);
        return (int) v;
    }

    private static double number(JsonElement e, String path, double lo, double hi) {
        if (!(e instanceof JsonPrimitive p) || !p.isNumber()) throw new Diagnostic("TYPE", path, "须为数");
        double v = p.getAsDouble();
        if (!Double.isFinite(v) || v < lo || v > hi) throw new Diagnostic("RANGE", path, "须在 " + fmt(lo) + "–" + fmt(hi) + "，收到 " + p);
        return v;
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    private static JsonObject object(JsonObject o, String key, String path) {
        JsonElement e = required(o, key, path);
        if (!(e instanceof JsonObject obj)) throw new Diagnostic("TYPE", path, "须为对象");
        return obj;
    }

    private static JsonArray array(JsonObject o, String key, String path, boolean req) {
        if (!o.has(key)) {
            if (req) throw new Diagnostic("REQUIRED", path, "缺少 " + key);
            return null;
        }
        if (!(o.get(key) instanceof JsonArray a)) throw new Diagnostic("TYPE", path, "须为数组");
        return a;
    }

    private static JsonArray strings(List<String> values) {
        JsonArray out = new JsonArray();
        values.forEach(out::add);
        return out;
    }
}
