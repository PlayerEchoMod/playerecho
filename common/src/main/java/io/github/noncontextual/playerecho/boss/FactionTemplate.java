package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.kits.FactionDefs;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** icon：自建模板的目录图标（物品注册 id，只用于显示，可为 null） */
public record FactionTemplate(String id, String name, String army, List<String> aliases, List<Squad> squads,
                              JsonObject settings, String icon) {
    public enum Mode { PORTAL, STEALTH, AIRDROP, HORN, INSTANT, WITH_LEADER }
    public enum After { ATTACK, FOLLOW }

    public record Entrance(Mode mode, JsonObject settings) {
        public Mode resolvedMode(Mode leader) { return mode == Mode.WITH_LEADER ? leader : mode; }

        public FactionDefs.EntrySheet sheet(Mode leader) {
            var path = switch (resolvedMode(leader)) {
                case PORTAL -> FactionDefs.EntryPath.GATE;
                case STEALTH, HORN, AIRDROP -> FactionDefs.EntryPath.HORN;
                default -> FactionDefs.EntryPath.INSTANT;
            };
            if (settings.has("path")) path = FactionDefs.EntryPath.valueOf(
                    settings.get("path").getAsString().toUpperCase(java.util.Locale.ROOT));
            return new FactionDefs.EntrySheet(path,
                    settings.has("invisibilityTicks") ? Math.clamp(settings.get("invisibilityTicks").getAsInt(), 0, 12000) : -1);
        }
    }

    public record Skill(String id, JsonObject settings) {}
    /**
     * preset = 用军队哪位领袖的信物（军队文件 leaders 的 id；null = 军队的第一位领袖），ontology §7 取代旧的时期；
     * order / stance = 编制文件的常驻指令与交战姿态（protocols_1217 §4；null = 按 after）；
     * waves = 分波入场（protocols_1217 §4）：最后一波之前每波派哪些位置、各至多几人；空 = 一次全出
     */
    public record Squad(String preset, List<Position> positions, Entrance entrance, Map<String, Entrance> entrances, After after,
                        JsonObject order, String stance, List<Map<String, Integer>> waves) {
        public Squad {
            positions = List.copyOf(positions);
            entrances = Map.copyOf(entrances);
            waves = List.copyOf(waves);
            if (order != null) order = order.deepCopy();
        }

        public Squad(String preset, List<Position> positions, Entrance entrance, Map<String, Entrance> entrances, After after) {
            this(preset, positions, entrance, entrances, after, null, null, List.of());
        }

        public int size() { return positions.stream().mapToInt(Position::count).sum(); }

        public Position commander() {
            return positions.stream().filter(Position::leads).findFirst().orElse(null);
        }

        public Entrance arrival(Position p) { return entrances.getOrDefault(p.id(), entrance); }

        public List<Skill> skills() {
            return commander() == null ? List.of() : FactionTemplateLoader.skills(commander().value().lead().skills());
        }

        public Squad update(Position row) {
            var rows = new ArrayList<>(positions);
            Position.set(rows, row);
            var modes = new LinkedHashMap<>(entrances);
            if (row.count() == 0) {
                rows.remove(row);
                modes.remove(row.id());
            } else if (row.leads()) modes.putIfAbsent(row.id(), FactionTemplateLoader.entrance(Mode.INSTANT));
            return new Squad(preset, rows, row.leads() && row.count() == 0 && entrance.mode() == Mode.WITH_LEADER
                    ? FactionTemplateLoader.entrance(Mode.INSTANT) : entrance, modes, after, order, stance, waves);
        }

        public Squad withArrival(Position row, Entrance updated) {
            var modes = new LinkedHashMap<>(entrances);
            modes.put(row.id(), updated);
            return new Squad(preset, positions, entrance, modes, after, order, stance, waves);
        }

        public Squad withEntrances(Entrance updated, Map<String, Entrance> rows) { return new Squad(preset, positions, updated, rows, after, order, stance, waves); }
        public Squad withEntrance(Entrance updated) { return new Squad(preset, positions, updated, entrances, after, order, stance, waves); }
        public Squad withAfter(After updated) { return new Squad(preset, positions, entrance, entrances, updated, order, stance, waves); }
        public Squad withPreset(String updated) { return new Squad(updated, positions, entrance, entrances, after, order, stance, waves); }
        public Squad withPositions(List<Position> updated) { return new Squad(preset, updated, entrance, entrances, after, order, stance, waves); }
    }

    public FactionTemplate effective(java.util.UUID owner) {
        var result = new ArrayList<Squad>();
        for (var s : squads) {
            var rows = io.github.noncontextual.playerecho.army.Positions.effective(owner, id, result.size(), s.positions());
            result.add(s.withPositions(rows));
        }
        return withSquads(result);
    }

    /** 按给定的存档根（含 factionOverrides）算覆盖后的模板：阵营页按草稿里的覆盖预览与校验 */
    public FactionTemplate effective(JsonObject root) {
        var result = new ArrayList<Squad>();
        for (var s : squads) {
            var rows = io.github.noncontextual.playerecho.army.Positions.effective(root, id, result.size(), s.positions());
            result.add(s.withPositions(rows));
        }
        return withSquads(result);
    }

    public int size() {
        return squads.stream().mapToInt(Squad::size).sum();
    }


    /** 自建阵营可勾选的阵营技能清单（存于 settings.skills，与成员授权正交） */
    public static final List<String> FACTION_SKILLS = io.github.noncontextual.playerecho.kits.Abilities.SELECTABLE;

    public io.github.noncontextual.playerecho.kits.Abilities.Grant permissions(Squad squad) {
        return new io.github.noncontextual.playerecho.kits.Abilities.Grant(army, squad == null ? null : squad.preset(), java.util.Set.copyOf(factionSkills()));
    }

    /** 召出的军队给成员的能力授权（settings.memberGrants，Abilities.grantKey 写法，ontology §5.1）；认不出的项不收 */
    public List<String> memberGrants() {
        if (settings == null || !(settings.get(io.github.noncontextual.playerecho.world.SettingKey.ROLE_SKILL.save) instanceof com.google.gson.JsonArray a)) return List.of();
        var out = new ArrayList<String>();
        for (var e : a) if (e.isJsonPrimitive() && io.github.noncontextual.playerecho.kits.Abilities.grantAbility(e.getAsString()) != null) out.add(e.getAsString());
        return List.copyOf(out);
    }

    public String leaderKit() {
        return settings != null && settings.has("leaderKit") && settings.get("leaderKit").isJsonPrimitive()
                ? settings.get("leaderKit").getAsString() : null;
    }

    public FactionTemplate withLeaderKit(String ref) {
        JsonObject next = settings == null ? new JsonObject() : settings.deepCopy();
        if (ref == null || ref.isBlank()) next.remove("leaderKit");
        else next.addProperty("leaderKit", ref);
        return new FactionTemplate(id, name, army, aliases, squads, next, icon);
    }

    public List<String> factionSkills() {
        if (settings == null || !settings.has("skills") || !settings.get("skills").isJsonArray()) return List.of();
        var out = new ArrayList<String>();
        for (var e : settings.getAsJsonArray("skills")) if (e.isJsonPrimitive()) out.add(e.getAsString());
        return List.copyOf(out);
    }

    public FactionTemplate withFactionSkills(List<String> ids) {
        JsonObject next = settings == null ? new JsonObject() : settings.deepCopy();
        var arr = new com.google.gson.JsonArray();
        if (ids != null) for (String s : ids) if (FACTION_SKILLS.contains(s)) arr.add(s);
        if (arr.isEmpty()) next.remove("skills");
        else next.add("skills", arr);
        return new FactionTemplate(id, name, army, aliases, squads, next, icon);
    }

    public FactionTemplate withName(String updated) {
        return new FactionTemplate(id, updated, army, aliases, squads, settings, icon);
    }

    public FactionTemplate withIcon(String updated) {
        return new FactionTemplate(id, name, army, aliases, squads, settings, updated);
    }

    public FactionTemplate withSquads(List<Squad> updated) {
        return new FactionTemplate(id, name, army, aliases, List.copyOf(updated), settings, icon);
    }

    public FactionTemplate withSquad(int index, Squad updated) {
        var revised = new ArrayList<>(squads);
        revised.set(index, updated);
        return withSquads(revised);
    }
}
