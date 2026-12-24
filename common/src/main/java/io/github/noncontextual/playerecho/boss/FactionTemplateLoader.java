package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.boss.FactionTemplate.After;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Entrance;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Mode;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Skill;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Squad;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.world.SettingKey;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class FactionTemplateLoader {
    /** 存档里自建模板的格式：5 = 位置行 {id, bot, count, field?, lead?}、编队 preset（rc.4 的 schema 4 由 migrate 在读玩家分区时改写） */
    public static final int SCHEMA = 5;
    public static final int MAX_MEMBERS = 700;
    /** 召唤计划里领袖那一行的 id（领袖不写在编制里，由军队文件 leaders 拼进来） */
    public static final String LEAD = "lead";
    private static final class Builtins {
        static final Map<String, FactionTemplate> TEMPLATES = readBuiltins();
    }

    private FactionTemplateLoader() {}

    /** 内置或数据包军队的领袖 id（别名全服不重复，数据包加载时校验）；没有为 null */
    public static FactionTemplate builtin(String id) {
        String key = id.toLowerCase(Locale.ROOT);
        var t = Builtins.TEMPLATES.get(key);
        return t != null ? t : packs().get(key);
    }

    /** 召唤计划的来源文件（数据失败记录用） */
    static String file(String id) {
        var t = builtin(id);
        return t == null ? "factions" : "factions/" + t.army() + ".json leaders[" + id + "]";
    }

    /** 内置军队与数据包军队的召唤计划（军队目录、召唤补全、生成页套用都列这些）；内置在前 */
    public static List<FactionTemplate> builtins() {
        var out = new ArrayList<>(Builtins.TEMPLATES.values());
        out.addAll(packs().values());
        return List.copyOf(out);
    }

    /** 军队卡的 id 前缀（没有 Bot 领袖的军队在目录里也有一格，protocols_1217 §3「空数组 = 只能由玩家当领袖」） */
    public static final String ARMY_CARD = "army:";

    /** 没有 Bot 领袖（leaders 为空）的内置与数据包军队：各一张只读卡（没有编队，不能召唤、套用、复制） */
    public static List<FactionTemplate> leaderlessArmies() {
        var registry = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        var armies = new java.util.LinkedHashSet<>(registry.factionIds());
        armies.addAll(io.github.noncontextual.playerecho.brain.data.ContentRegistry.packArmyIds());
        for (var t : builtins()) armies.remove(t.army());
        var out = new ArrayList<FactionTemplate>();
        for (String army : armies)
            if (io.github.noncontextual.playerecho.kits.FactionDefs.leaderIds(army).isEmpty())
                out.add(new FactionTemplate(ARMY_CARD + army, io.github.noncontextual.playerecho.kits.FactionDefs.name(army), army, List.of(), List.of(), new JsonObject(), null));
        return List.copyOf(out);
    }

    public static boolean armyCard(FactionTemplate t) {
        return t.id().startsWith(ARMY_CARD) && t.squads().isEmpty();
    }

    /** 只有 jar 内置的（数据包别名查重用） */
    public static List<FactionTemplate> presets() {
        return List.copyOf(Builtins.TEMPLATES.values());
    }

    /** 这份计划来自数据包军队 */
    public static boolean pack(FactionTemplate t) {
        return t != null && io.github.noncontextual.playerecho.brain.data.ContentRegistry.packArmyIds().contains(t.army());
    }

    /** 数据包领袖别名不能用的名字：内置召唤计划的名字与别名、独立 Bot 的召唤名（不区分大小写） */
    public static java.util.Set<String> reservedAliases() {
        java.util.Set<String> out = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (var t : presets()) {
            out.add(t.name());
            out.addAll(t.aliases());
        }
        out.addAll(io.github.noncontextual.playerecho.kits.KitIds.summonBotNames());
        return out;
    }

    private static int packVersion = -1;
    private static Map<String, FactionTemplate> packTemplates = Map.of();

    /** 数据包军队 leaders 的每一项，同内置的拼法；随数据包发布重算 */
    public static synchronized Map<String, FactionTemplate> packs() {
        int now = io.github.noncontextual.playerecho.brain.data.ContentRegistry.packVersion();
        if (now == packVersion) return packTemplates;
        var templates = new LinkedHashMap<String, FactionTemplate>();
        for (String army : io.github.noncontextual.playerecho.brain.data.ContentRegistry.packArmyIds())
            for (String id : io.github.noncontextual.playerecho.kits.FactionDefs.leaderIds(army)) {
                try {
                    templates.put(id, builtin(army, io.github.noncontextual.playerecho.kits.FactionDefs.leader(army, id)));
                } catch (RuntimeException invalid) {
                    ModLog.dataFailure("factions/" + army + ".json leaders[" + id + "]", invalid);
                }
            }
        packTemplates = Collections.unmodifiableMap(templates);
        packVersion = now;
        return packTemplates;
    }

    /**
     * 内置召唤计划 = 各军队文件 leaders 的每一项（protocols_1217 §3、§7）：id 为领袖 id，名字与别名取 aliases，编队取 squads 里的编制文件，
     * 领袖行由项里的 bot / entrance 拼成。兵的出场：军队菜单有地狱门 = 门（门数与成对 / 涌出取 gateSkills），否则取 deploy.troops，都没有 = 直接到场；
     * 领袖的自动化配方 = 信物开着的可选能力（菜单顺序），没有地狱门而开着号角的再加号角两条；Bot 首领各自的运行参数取 boss_defaults.json botLeaders
     */
    private static FactionTemplate solo(String ref, List<String> aliases) {
        String person = io.github.noncontextual.playerecho.kits.FactionDefs.person(ref);
        if (person == null) throw new IllegalArgumentException("Expected a person Bot: " + ref);
        String name = io.github.noncontextual.playerecho.kits.PresetDefs.accountName(person);
        java.util.UUID id = java.util.UUID.nameUUIDFromBytes(("playerecho:" + ref).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var row = Position.bot(ref, 1);
        return new FactionTemplate(id.toString(), name, io.github.noncontextual.playerecho.kits.FactionDefs.customArmy(id), aliases,
                List.of(emptySquad().withPositions(List.of(row))), new JsonObject(), null);
    }

    private static Map<String, FactionTemplate> readBuiltins() {
        var templates = new LinkedHashMap<String, FactionTemplate>();
        for (String army : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds())
            for (String id : io.github.noncontextual.playerecho.kits.FactionDefs.leaderIds(army)) {
                var leader = io.github.noncontextual.playerecho.kits.FactionDefs.leader(army, id);
                try {
                    templates.put(id, builtin(army, leader));
                } catch (RuntimeException invalid) {
                    ModLog.dataFailure("factions/" + army + ".json leaders[" + id + "]", invalid);
                }
            }
        var solos = object(JamatoBoss.defaults(), "soloBots");
        var refs = new java.util.LinkedHashSet<>(solos.keySet());
        for (String alias : KitIds.summonBotNames()) refs.add(KitIds.summonBot(alias));
        for (String ref : refs) {
            try {
                var aliases = solos.has(ref) ? io.github.noncontextual.playerecho.kits.FactionDefs.strings(solos, ref) : List.<String>of();
                var template = solo(ref, aliases);
                templates.put(template.id(), template);
            } catch (RuntimeException invalid) {
                String source = solos.has(ref) ? "boss_defaults.json soloBots" : "key_aliases.json summonBots";
                ModLog.dataFailure(source + "[" + ref + "]", invalid);
            }
        }
        return Collections.unmodifiableMap(templates);
    }

    private static FactionTemplate builtin(String army, io.github.noncontextual.playerecho.kits.FactionDefs.Leader leader) {
        JsonObject entry = leader.entry();
        JsonObject side = leader.bot() == null ? new JsonObject() : object(JamatoBoss.defaults().getAsJsonObject("botLeaders"), leader.bot());
        JsonObject settings = object(side, "settings").deepCopy();
        JsonObject armyFile = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().configuredFaction(army);
        if (armyFile.has("targetRadius")) settings.add("targetRadius", armyFile.get("targetRadius"));
        if (leader.opens().contains(io.github.noncontextual.playerecho.kits.Abilities.TNT_MINECART)
                && abilityParam(armyFile, io.github.noncontextual.playerecho.kits.Abilities.TNT_MINECART, "cooldown") instanceof JsonPrimitive cd)
            settings.add("abilityCooldown", cd);
        List<Squad> squads = new ArrayList<>();
        for (String ref : leader.squads()) {
            JsonObject file = io.github.noncontextual.playerecho.kits.FactionDefs.squadFile(ref);
            if (file == null) throw new IllegalArgumentException("missing squad " + ref);
            var rows = new ArrayList<Position>();
            var modes = new LinkedHashMap<String, Entrance>();
            boolean lead = squads.isEmpty() && leader.bot() != null && JsonReq.boolOr(entry, "spawnLeader", true);
            if (lead) {
                rows.add(Position.leader(LEAD, leader.bot(), leaderSkills(armyFile, leader, object(side, "abilities")),
                        side.has("addItems") ? addItems(object(side, "addItems")) : null));
                if (entry.has("entrance")) modes.put(LEAD, entrance(entry, "entrance"));
            }
            rows.addAll(Position.read(array(file, "positions"), true));
            if (file.has("entrances")) {
                var entries = object(file, "entrances");
                for (var key : entries.keySet()) modes.put(key, entrance(entries, key));
            }
            var mode = memberEntrance(armyFile);
            squads.add(check(new Squad(leader.id(), List.copyOf(rows), mode, modes, After.valueOf(string(file, "after").toUpperCase(Locale.ROOT)),
                    file.get("order") instanceof JsonObject order ? order : null, file.get("stance") instanceof JsonPrimitive stance ? stance.getAsString() : null, waves(file))));
        }
        var aliases = leader.aliases();
        var template = new FactionTemplate(leader.id(), aliases.getFirst(), army, List.copyOf(aliases.subList(1, aliases.size())), List.copyOf(squads), settings, null);
        if (squads.isEmpty() || template.size() > MAX_MEMBERS) throw new IllegalArgumentException("Invalid squad count or roster size");
        return template;
    }

    /** 军队文件 abilityParams 里一项能力的一个参数；没有为 null */
    public static JsonElement abilityParam(JsonObject armyFile, String ability, String key) {
        return armyFile != null && armyFile.get("abilityParams") instanceof JsonObject params && params.get(ability) instanceof JsonObject p ? p.get(key) : null;
    }

    private static Entrance memberEntrance(JsonObject armyFile) {
        var menu = io.github.noncontextual.playerecho.kits.FactionDefs.strings(armyFile, "abilities");
        if (menu.contains(io.github.noncontextual.playerecho.kits.Abilities.NETHER_GATE)) {
            JsonObject gates = object(armyFile, "gateSkills");
            var config = new JsonObject();
            config.addProperty("path", "gate");
            config.addProperty("invisibilityTicks", 0);
            config.addProperty("mode", "portal");
            for (var key : List.of(SettingKey.GATES.save, SettingKey.DEPLOY.save)) if (gates.has(key)) config.add(key, gates.get(key));
            return new Entrance(Mode.PORTAL, config);
        }
        if (object(armyFile, SettingKey.DEPLOY.save).has("troops")) return entrance(object(armyFile, SettingKey.DEPLOY.save), "troops");
        return entrance(Mode.INSTANT);
    }

    /** 配方参数：军队 abilityParams 打底，这位 Bot 首领自己的（botLeaders.abilities）逐项盖上 */
    private static JsonArray leaderSkills(JsonObject armyFile, io.github.noncontextual.playerecho.kits.FactionDefs.Leader leader, JsonObject own) {
        var out = new JsonArray();
        JsonObject base = object(armyFile, "abilityParams");
        for (String id : leader.opens()) {
            if (!io.github.noncontextual.playerecho.kits.Abilities.SELECTABLE.contains(id)) continue;
            JsonObject p = base.get(id) instanceof JsonObject b ? b.deepCopy() : null;
            if (own.get(id) instanceof JsonObject o) {
                if (p == null) p = new JsonObject();
                for (var e : o.entrySet()) p.add(e.getKey(), e.getValue().deepCopy());
            }
            if (p != null) {
                var row = p;
                row.addProperty("ability", id);
                out.add(row);
            } else out.add(id);
        }
        var menu = io.github.noncontextual.playerecho.kits.FactionDefs.strings(armyFile, "abilities");
        if (leader.opens().contains(io.github.noncontextual.playerecho.kits.Abilities.HORN) && !menu.contains(io.github.noncontextual.playerecho.kits.Abilities.NETHER_GATE)) {
            out.add("hornRaid");
            out.add("hornReinforce");
        }
        return out;
    }

    static FactionTemplate parse(JsonObject input) {
        int version = JsonReq.exactInteger(input, "schema");
        if (version != SCHEMA) throw new IllegalArgumentException("Expected faction template schema " + SCHEMA + ", got " + version);
        String id = string(input, "id");
        String name = string(input, "name");
        String army = string(input, "army");
        if (!id.matches("[a-z0-9_-]+") || name.length() > 50 || name.indexOf('§') >= 0 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid template id or name");
        List<Squad> squads = new ArrayList<>();
        for (var row : array(input, "squads")) squads.add(squad(row.getAsJsonObject()));
        var template = new FactionTemplate(id, name, army, array(input, "aliases").asList().stream().map(JsonElement::getAsString).toList(),
                List.copyOf(squads), object(input, "settings").deepCopy(), input.has("icon") ? string(input, "icon") : null);
        if (squads.isEmpty() || squads.size() > MAX_MEMBERS || template.size() > MAX_MEMBERS)
            throw new IllegalArgumentException("Invalid squad count or roster size");
        return template;
    }

    private static Squad squad(JsonObject row) {
        String preset = row.has("preset") ? string(row, "preset") : null;
        var modes = new LinkedHashMap<String, Entrance>();
        if (row.has("entrances")) {
            var entries = object(row, "entrances");
            for (var key : entries.keySet()) modes.put(key, entrance(entries, key));
        }
        return check(new Squad(preset, Position.read(array(row, "positions"), true), entrance(row, "entrance"), modes,
                After.valueOf(string(row, "after").toUpperCase(Locale.ROOT)), null, null, waves(row)));
    }

    /** 每波：位置 id → 至多几人，"all" = 这一行全部 */
    private static List<Map<String, Integer>> waves(JsonObject in) {
        if (!in.has("waves")) return List.of();
        var out = new ArrayList<Map<String, Integer>>();
        for (var e : array(in, "waves")) {
            var wave = new LinkedHashMap<String, Integer>();
            for (var row : e.getAsJsonObject().entrySet())
                wave.put(row.getKey(), "all".equals(row.getValue().getAsString()) ? Integer.MAX_VALUE : row.getValue().getAsInt());
            out.add(wave);
        }
        return out;
    }

    private static Squad check(Squad result) {
        var mode = result.entrance();
        if (mode.mode() == Mode.WITH_LEADER && result.commander() == null || mode.mode() == Mode.HORN)
            throw new IllegalArgumentException("Invalid member entrance");
        if (result.commander() != null) {
            var leader = result.commander();
            if (result.arrival(leader).mode() == Mode.WITH_LEADER) throw new IllegalArgumentException("Invalid leader entrance");
            if (leader.value().lead().addItems() != null) addItems(leader.value().lead().addItems());
            for (var skill : result.skills()) {
                if (!skill.settings().has("positions")) continue;
                var counts = object(skill.settings(), "positions");
                for (String id : counts.keySet()) {
                    if (result.positions().stream().noneMatch(p -> p.id().equals(id) && p.reserve() > 0))
                        throw new IllegalArgumentException("unknown reserve position " + id);
                    int count = JsonReq.exactInteger(counts, id);
                    if (count < 1 || count > MAX_MEMBERS) throw new IllegalArgumentException("invalid reserve count " + id);
                }
            }
        }
        return result;
    }

    /** 格位（0–40，同 kit 格位）→ 一件物品（同 kits/ 的物品写法）；物品本身到领 kit 时才解码 */
    private static JsonObject addItems(JsonObject input) {
        if (input.isEmpty()) throw new IllegalArgumentException("addItems is empty");
        for (var e : input.entrySet()) {
            int slot;
            try { slot = Integer.parseInt(e.getKey()); } catch (NumberFormatException bad) { throw new IllegalArgumentException("Invalid addItems slot: " + e.getKey()); }
            if (slot < 0 || slot > 40 || !e.getKey().equals(Integer.toString(slot)) || !(e.getValue() instanceof JsonObject item)
                    || !(item.get("id") instanceof JsonPrimitive id) || !id.isString())
                throw new IllegalArgumentException("Invalid addItems entry: " + e.getKey());
        }
        return input.deepCopy();
    }

    public static Squad emptySquad() {
        return new Squad(null, List.of(), entrance(Mode.INSTANT), Map.of(), After.ATTACK);
    }

    public static Entrance entrance(Mode mode) {
        var settings = new JsonObject();
        settings.addProperty("mode", modeKey(mode));
        return new Entrance(mode, settings);
    }

    private static String modeKey(Mode mode) {
        return switch (mode) {
            case WITH_LEADER -> "withLeader";
            default -> mode.name().toLowerCase(Locale.ROOT);
        };
    }

    static JsonObject encode(FactionTemplate template) {
        var data = new JsonObject();
        data.addProperty("schema", SCHEMA);
        data.addProperty("id", template.id());
        data.addProperty("name", template.name());
        data.addProperty("army", template.army());
        var aliases = new JsonArray();
        template.aliases().forEach(aliases::add);
        data.add("aliases", aliases);
        var squads = new JsonArray();
        for (Squad squad : template.squads()) {
            var row = new JsonObject();
            if (squad.preset() != null) row.addProperty("preset", squad.preset());
            row.add("positions", Position.json(squad.positions()));
            var entrances = new JsonObject();
            squad.entrances().forEach((id, mode) -> entrances.add(id, encodeEntrance(mode)));
            row.add("entrances", entrances);
            row.add("entrance", encodeEntrance(squad.entrance()));
            row.addProperty("after", squad.after().name().toLowerCase(Locale.ROOT));
            if (!squad.waves().isEmpty()) {
                var waves = new JsonArray();
                for (var wave : squad.waves()) {
                    var rows = new JsonObject();
                    wave.forEach((id, most) -> rows.add(id, most == Integer.MAX_VALUE ? new JsonPrimitive("all") : new JsonPrimitive(most)));
                    waves.add(rows);
                }
                row.add("waves", waves);
            }
            squads.add(row);
        }
        data.add("squads", squads);
        data.add("settings", template.settings().deepCopy());
        if (template.icon() != null) data.addProperty("icon", template.icon());
        return data;
    }

    private static JsonObject encodeEntrance(Entrance entrance) {
        var row = entrance.settings().deepCopy();
        row.addProperty("mode", modeKey(entrance.mode()));
        return row;
    }

    private static Entrance entrance(JsonObject row, String key) {
        JsonObject config = object(row, key);
        Mode mode = switch (string(config, "mode")) {
            case "portal" -> Mode.PORTAL;
            case "stealth" -> Mode.STEALTH;
            case "airdrop" -> Mode.AIRDROP;
            case "horn" -> Mode.HORN;
            case "instant" -> Mode.INSTANT;
            case "withLeader" -> Mode.WITH_LEADER;
            default -> throw new IllegalArgumentException("Invalid entrance mode");
        };
        return new Entrance(mode, config.deepCopy());
    }

    static List<Skill> skills(JsonArray rows) {
        List<Skill> out = new ArrayList<>();
        var ids = new HashSet<String>();
        for (var value : rows) {
            JsonObject settings = value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
            String id = value.isJsonObject() ? string(settings, "ability") : value.getAsString();
            if (!io.github.noncontextual.playerecho.kits.Abilities.recipe(id) || !ids.add(id)) throw new IllegalArgumentException("Invalid or repeated skill: " + id);
            out.add(new Skill(id, settings.deepCopy()));
        }
        return List.copyOf(out);
    }

    private static String string(JsonObject row, String key) {
        if (!(row.get(key) instanceof JsonPrimitive value) || !value.isString() || value.getAsString().isBlank())
            throw new IllegalArgumentException("Missing or invalid " + key);
        return value.getAsString();
    }

    private static JsonArray array(JsonObject row, String key) {
        return row.has(key) ? row.getAsJsonArray(key) : new JsonArray();
    }

    private static JsonObject object(JsonObject row, String key) {
        return row.has(key) ? row.getAsJsonObject(key) : new JsonObject();
    }
}
