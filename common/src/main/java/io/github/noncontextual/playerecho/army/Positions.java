package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.world.WorldState;

import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import java.util.List;
import java.util.UUID;

public final class Positions {
    private Positions() {}

    /**
     * 生在这一行的兵的出生身份（Placement）：领袖行 = leader；有账号的行（Position.aux）= 人物 / 外援；内置兵种 Bot（preset:troop:…）= 兵种（troop，进兵种池）。
     * reserve = 生在 count − field 那一段；vanguard = 编制的第一行（行序即出兵顺序）
     */
    public static io.github.noncontextual.playerecho.unit.Placement placement(UUID owner, Position row, String ref,
                                                                           io.github.noncontextual.playerecho.unit.Placement.Address address,
                                                                           boolean solo, boolean reserve, boolean vanguard) {
        String account = row.aux();
        boolean troop = !row.leads() && account == null && ref != null && ref.startsWith(KitIds.PRESET + KitIds.TROOP);
        var seat = new io.github.noncontextual.playerecho.unit.Placement.Seat(row.leads(), troop, account,
                row.leads() ? row.value().lead().addItems() : null);
        return io.github.noncontextual.playerecho.unit.Placement.of(ref, owner, address, solo, reserve, seat, vanguard);
    }

    public static io.github.noncontextual.playerecho.unit.Placement placement(UUID owner, Position row, String ref,
                                                                           io.github.noncontextual.playerecho.unit.Placement.Address address, boolean solo) {
        return placement(owner, row, ref, address, solo, row.reserveOnly(), false);
    }

    /**
     * 这一行是不是先头（出兵、补兵排在前面）：编制的第一行是兵种行、且后面还有别的兵种家族的兵种行（A 部分的过渡规则：
     * 转换时把 rc.4 的 vanguard 兵种行排在了最前；C 部分按 ontology §9 改为整张表按行序出兵）
     */
    public static boolean vanguard(List<Position> rows, Position row) {
        Position first = null;
        for (var p : rows) if (!p.leads()) { first = p; break; }
        if (first == null || !first.id().equals(row.id()) || first.aux() != null) return false;
        String family = Squad.family(first.bot());
        return rows.stream().anyMatch(p -> !p.leads() && p.aux() == null && !family.equals(Squad.family(p.bot())));
    }

    public static boolean letters(UUID owner, Position row) {
        var entries = Players.entries(owner);
        var bot = entries.bot(row.bot());
        return bot != null && entries.letters(BotEntries.toPlayer(bot));
    }

    public static Position effectiveRow(UUID owner, Position row) {
        var rows = effective(owner, null, 0, List.of(row.count(Math.max(1, row.count()))));
        return rows.isEmpty() ? row.count(0) : rows.getFirst().count(row.count());
    }

    public static Position overlay(Position p, String selected, Integer count, boolean removed, String replacement) {
        if (count != null) p = p.count(count);
        if (selected != null) return p.choose(selected);
        if (removed) return p.count(0);
        return replacement == null ? p : p.choose(replacement);
    }

    public static List<Position> effective(UUID owner, String template, int squad, List<Position> rows) {
        if (owner == null || WorldState.players() == null) return rows;
        return effective(WorldState.players().read(owner), template, squad, rows);
    }

    /**
     * 玩家的覆盖（factionOverrides）：templates.&lt;模板&gt;.squads[i].positions 按行 id 改 Bot / 人数；
     * factions.&lt;组&gt;.replace / remove 按兵种 Bot 键改所有模板里这位的兵种行（领袖行不受影响）
     */
    public static List<Position> effective(com.google.gson.JsonObject root, String template, int squad, List<Position> rows) {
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
            String replacement = null;
            boolean removed = false;
            if (!p.leads() && overrides.get("factions") instanceof com.google.gson.JsonObject factions)
                for (var group : factions.entrySet()) {
                    if (!(group.getValue() instanceof com.google.gson.JsonObject f)) continue;
                    if (replacement == null && f.get("replace") instanceof com.google.gson.JsonObject replace && replace.get(p.bot()) instanceof com.google.gson.JsonPrimitive to) replacement = to.getAsString();
                    removed |= f.get("remove") instanceof com.google.gson.JsonArray gone && gone.contains(new com.google.gson.JsonPrimitive(p.bot()));
                }
            Position adjusted = overlay(p, selected, count, removed, replacement);
            if (adjusted.count() > 0) result.add(adjusted);
        }
        return List.copyOf(result);
    }

    public static Position auxiliary(String ref) {
        return Position.bot(ref, 1).rename(UnitSpec.AUXILIARY_PREFIX + ref);
    }

    public static Position named(String key) {
        var person = SquadPersons.byId(key);
        if (person == null) throw new IllegalArgumentException("未知账号槽：" + key);
        return named(person);
    }

    public static Position named(SquadPersons.Person person) {
        return Position.bot(person.spec().bot(), 1).rename(person.id());
    }

    static String botPath(Position p) { return "positions[" + p.id() + "].bot"; }

    public static String check(List<Position> rows, UUID owner, java.util.Set<String> names) {
        var entries = Players.entries(owner);
        for (var p : rows) {
            if (p.count() == 0) continue;
            String ref = p.bot();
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
