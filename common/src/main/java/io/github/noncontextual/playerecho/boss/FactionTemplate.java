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
    public record Squad(String era, List<Position> positions, Entrance entrance, Map<String, Entrance> entrances, After after) {
        public Squad {
            positions = List.copyOf(positions);
            entrances = Map.copyOf(entrances);
        }

        public int size() { return positions.stream().mapToInt(Position::count).sum(); }

        public Position commander() {
            return positions.stream().filter(Position::leads).findFirst().orElse(null);
        }

        public Entrance arrival(Position p) { return entrances.getOrDefault(p.id(), entrance); }

        public List<Skill> skills() {
            return commander() == null ? List.of() : FactionTemplateLoader.skills(commander().value().treatment().skills());
        }

        public Squad update(Position row) {
            var rows = new ArrayList<>(positions);
            Position.set(rows, row);
            var modes = new LinkedHashMap<>(entrances);
            if (row.count() == 0) {
                rows.remove(row);
                modes.remove(row.id());
            } else if (row.leads()) modes.putIfAbsent(row.id(), FactionTemplateLoader.entrance(Mode.INSTANT));
            return new Squad(era, rows, row.leads() && row.count() == 0 && entrance.mode() == Mode.WITH_LEADER
                    ? FactionTemplateLoader.entrance(Mode.INSTANT) : entrance, modes, after);
        }

        public Squad withArrival(Position row, Entrance updated) {
            var modes = new LinkedHashMap<>(entrances);
            modes.put(row.id(), updated);
            return new Squad(era, positions, entrance, modes, after);
        }

        public Squad withEntrance(Entrance updated) { return new Squad(era, positions, updated, entrances, after); }
        public Squad withAfter(After updated) { return new Squad(era, positions, entrance, entrances, updated); }
    }

    public FactionTemplate effective(java.util.UUID owner) {
        var result = new ArrayList<Squad>();
        for (var s : squads) {
            var era = FactionDefs.era(army, s.era());
            var rows = io.github.noncontextual.playerecho.army.Positions.effective(owner, id, result.size(), era, s.positions());
            result.add(new Squad(s.era(), rows, s.entrance(), s.entrances(), s.after()));
        }
        return withSquads(result);
    }

    /** 按给定的存档根（含 factionOverrides）算覆盖后的模板：阵营页按草稿里的覆盖预览与校验 */
    public FactionTemplate effective(JsonObject root) {
        var result = new ArrayList<Squad>();
        for (var s : squads) {
            var era = FactionDefs.era(army, s.era());
            var rows = io.github.noncontextual.playerecho.army.Positions.effective(root, id, result.size(), era, s.positions());
            result.add(new Squad(s.era(), rows, s.entrance(), s.entrances(), s.after()));
        }
        return withSquads(result);
    }

    public int size() {
        return squads.stream().mapToInt(Squad::size).sum();
    }

    public boolean solo() {
        return "none".equals(army);
    }

    /** 自建阵营可勾选的阵营技能清单（存于 settings.skills，与角色绑定自动技正交） */
    public static final List<String> FACTION_SKILLS = io.github.noncontextual.playerecho.army.ArmySkills.OPTIONS;

    public io.github.noncontextual.playerecho.army.ArmySkills permissions(Squad squad) {
        return new io.github.noncontextual.playerecho.army.ArmySkills(army, squad == null ? null : squad.era(), java.util.Set.copyOf(factionSkills()));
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
