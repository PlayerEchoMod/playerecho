package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.world.WorldState;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class Positions {
    private Positions() {}

    public static String ref(Position p, FactionDefs.Era era) {
        if (p.value().bot() != null) return p.value().bot();
        var key = Position.Troop.parse(era.faction(), p.troop());
        return period(p, era).defaultBot(key.rank());
    }

    public static FactionDefs.Era period(Position row, FactionDefs.Era era) {
        if (row.troop() == null) return era;
        var faction = Position.Troop.parse(era.faction(), row.troop()).faction();
        return faction.equals(era.faction()) ? era : FactionDefs.era(faction, null);
    }

    public static io.github.noncontextual.playerecho.unit.UnitRank rank(String faction, Position row) {
        if (row.troop() == null) return null;
        var key = Position.Troop.parse(faction, row.troop());
        return NullArmy.Rank.byKey(key.faction(), key.rank());
    }

    public static boolean letters(UUID owner, Position row, FactionDefs.Era era) {
        var entries = Players.entries(owner);
        var bot = entries.bot(ref(row, era));
        return bot != null && entries.letters(BotEntries.toPlayer(bot));
    }

    public static Position effectiveRow(UUID owner, FactionDefs.Era era, Position row) {
        var rows = effective(owner, null, 0, era, List.of(row.count(Math.max(1, row.count()))));
        return rows.isEmpty() ? row.count(0) : rows.getFirst().count(row.count());
    }

    public static Position overlay(Position p, String selected, Integer count, Map<String, String> replacements) {
        if (count != null) p = p.count(count);
        if (selected != null) return p.choose(selected);
        if (p.value().bot() != null || p.troop() == null || !replacements.containsKey(p.troop())) return p;
        String bot = replacements.get(p.troop());
        return bot == null ? p.count(0) : p.choose(bot);
    }

    public static List<Position> effective(UUID owner, String template, int squad, FactionDefs.Era era, List<Position> rows) {
        if (owner == null || WorldState.players() == null) return rows;
        return effective(WorldState.players().read(owner), template, squad, era, rows);
    }

    public static List<Position> effective(com.google.gson.JsonObject root, String template, int squad,
                                    FactionDefs.Era era, List<Position> rows) {
        if (!(root.get("factionOverrides") instanceof com.google.gson.JsonObject overrides)) return rows;
        var choices = new java.util.HashMap<String, com.google.gson.JsonObject>();
        if (template != null && overrides.get("templates") instanceof com.google.gson.JsonObject templates
                && templates.get(template) instanceof com.google.gson.JsonObject saved
                && saved.get("squads") instanceof com.google.gson.JsonArray squads && squad < squads.size()
                && squads.get(squad) instanceof com.google.gson.JsonObject group
                && group.get("positions") instanceof com.google.gson.JsonArray patches) {
            for (var raw : patches) {
                var patch = raw.getAsJsonObject();
                choices.put(patch.get("id").getAsString(), patch.getAsJsonObject("value"));
            }
        }
        var result = new java.util.ArrayList<Position>();
        for (var p : rows) {
            var patch = choices.get(p.id());
            String selected = patch != null && patch.get("bot") instanceof com.google.gson.JsonPrimitive b ? b.getAsString() : null;
            Integer count = patch != null && patch.has("count") ? patch.get("count").getAsBigDecimal().intValueExact() : null;
            var replacements = new java.util.HashMap<String, String>();
            if (p.troop() != null && overrides.get("factions") instanceof com.google.gson.JsonObject factions) {
                var key = Position.Troop.parse(era.faction(), p.troop());
                String faction = key.faction(), troop = key.rank();
                if (factions.get(faction) instanceof com.google.gson.JsonObject f) {
                    if (f.get("replace") instanceof com.google.gson.JsonObject replace && replace.has(troop))
                        replacements.put(p.troop(), replace.get(troop).getAsString());
                    if (f.get("remove") instanceof com.google.gson.JsonArray removed && removed.contains(new com.google.gson.JsonPrimitive(troop)))
                        replacements.put(p.troop(), null);
                }
            }
            Position adjusted = overlay(p, selected, count, replacements);
            if (adjusted.count() > 0) result.add(adjusted);
        }
        return List.copyOf(result);
    }

    public static Position auxiliary(String ref) {
        String id = UnitSpec.AUXILIARY_PREFIX + ref;
        return new Position(id, new Position.Value(Position.Treatment.aux(id), ref, 1, false));
    }

    public static Position named(String key) {
        var person = SquadPersons.byId(key);
        if (person == null) throw new IllegalArgumentException("未知账号槽：" + key);
        return new Position(key, new Position.Value(Position.Treatment.aux(key), person.spec().bot(), 1, false));
    }

    static String botPath(Position p) { return "positions[" + p.id() + "].value.bot"; }

    /** 兵种行在这个时期没有默认 Bot（JamatoP 没有 Wraith）：报时期缺这个兵种 */
    private static String troopMissing(Position p, FactionDefs.Era era) {
        var key = Position.Troop.parse(era.faction(), p.troop());
        var rank = NullArmy.Rank.byKey(key.faction(), key.rank());
        return period(p, era).missing(rank == null ? key.rank() : rank.label);
    }

    public static String check(List<Position> rows, FactionDefs.Era era, UUID owner, java.util.Set<String> names) {
        var entries = Players.entries(owner);
        for (var p : rows) {
            if (p.count() == 0) continue;
            String ref = ref(p, era);
            if (ref == null) return troopMissing(p, era);
            var bot = entries.bot(ref);
            String path = botPath(p);
            if (bot == null) return path + " 无效：" + ref;
            String problem = entries.problem(BotEntries.toPlayer(bot));
            if (problem != null) return path + " " + problem;
            if (bot.nick() != null && (p.count() > 1 || !names.add(bot.nick().toLowerCase(java.util.Locale.ROOT))))
                return path + " 固定名重复：" + bot.nick();
        }
        return null;
    }
}
