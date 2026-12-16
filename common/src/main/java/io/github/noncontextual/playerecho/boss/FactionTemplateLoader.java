package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.boss.FactionTemplate.After;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Entrance;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Mode;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Skill;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Squad;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.platform.Platform;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class FactionTemplateLoader {
    public static final int SCHEMA = 4;
    public static final int MAX_MEMBERS = 700;
    private static final String PATH = "fakesoldiers/bosses";
    private static final Set<String> SKILLS = Set.of("hornRaid", "hornReinforce", "cinderRaid", "cinderReinforce",
            "tntMinecart", "witherCannon", "antiMaceGate", "mobOrbital",
            "orbitalCannon", "wolfCannon", "gate.reinforce", "gate.raid", "gate.popWave");
    private static final class Builtins {
        static final Map<String, FactionTemplate> TEMPLATES = readBuiltins();
    }

    private FactionTemplateLoader() {}

    public static FactionTemplate builtin(String id) {
        return Builtins.TEMPLATES.get(id.toLowerCase(Locale.ROOT));
    }

    /** 内置模板文件的路径（数据失败记录用） */
    static String file(String id) {
        return PATH + "/" + id + ".json";
    }

    public static List<FactionTemplate> builtins() {
        return List.copyOf(Builtins.TEMPLATES.values());
    }

    private static Map<String, FactionTemplate> readBuiltins() {
        var templates = new LinkedHashMap<String, FactionTemplate>();
        try {
            var url = FactionTemplateLoader.class.getResource("/" + PATH);
            var dir = url != null && "file".equals(url.getProtocol()) ? Optional.of(Path.of(url.toURI())) : Platform.I.modFile(PATH);
            if (dir.isEmpty()) throw new IOException("Missing built-in faction template directory");
            try (var files = Files.list(dir.get())) {
                for (var file : files.filter(path -> path.toString().endsWith(".json")).sorted().toList()) {
                    String name = file.getFileName().toString();
                    try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                        var template = parse(JsonParser.parseReader(reader).getAsJsonObject());
                        if (!name.equals(template.id() + ".json")) throw new IllegalArgumentException("Template id must match file name");
                        templates.put(template.id(), template);
                    } catch (IOException | RuntimeException invalid) {
                        ModLog.dataFailure(PATH + "/" + name, invalid);
                    }
                }
            }
        } catch (IOException | URISyntaxException invalid) {
            ModLog.dataFailure(PATH, invalid);
        }
        return Collections.unmodifiableMap(templates);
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
        String era = row.has("era") ? string(row, "era") : null;
        var modes = new LinkedHashMap<String, Entrance>();
        var rows = Position.read(array(row, "positions"), true);
        if (row.has("entrances")) {
            var entries = object(row, "entrances");
            for (var key : entries.keySet()) modes.put(key, entrance(entries, key));
        }
        var mode = entrance(row, "entrance");
        var result = new Squad(era, rows, mode, modes, After.valueOf(string(row, "after").toUpperCase(Locale.ROOT)));
        if (mode.mode() == Mode.WITH_LEADER && result.commander() == null || mode.mode() == Mode.HORN)
            throw new IllegalArgumentException("Invalid member entrance");
        if (result.commander() != null) {
            var leader = result.commander();
            if (result.arrival(leader).mode() == Mode.WITH_LEADER) throw new IllegalArgumentException("Invalid leader entrance");
            if (leader.value().treatment().addItems() != null) addItems(leader.value().treatment().addItems());
            for (var skill : result.skills()) {
                if (!skill.settings().has("positions")) continue;
                var counts = object(skill.settings(), "positions");
                for (String id : counts.keySet()) {
                    if (rows.stream().noneMatch(p -> p.id().equals(id) && p.value().reserve()))
                        throw new IllegalArgumentException("unknown reserve position " + id);
                    int count = JsonReq.exactInteger(counts, id);
                    if (count < 1 || count > MAX_MEMBERS) throw new IllegalArgumentException("invalid reserve count " + id);
                }
            }
        }
        return result;
    }
    /** 格位（0–40，同 kit 格位）→ 一件物品（boss_kits.json 的物品写法）；物品本身到领 kit 时才解码 */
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
            if (squad.era() != null) row.addProperty("era", squad.era());
            row.add("positions", Position.json(squad.positions()));
            var entrances = new JsonObject();
            squad.entrances().forEach((id, mode) -> entrances.add(id, encodeEntrance(mode)));
            row.add("entrances", entrances);
            row.add("entrance", encodeEntrance(squad.entrance()));
            row.addProperty("after", squad.after().name().toLowerCase(Locale.ROOT));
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
            if (!SKILLS.contains(id) || !ids.add(id)) throw new IllegalArgumentException("Invalid or repeated skill: " + id);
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
