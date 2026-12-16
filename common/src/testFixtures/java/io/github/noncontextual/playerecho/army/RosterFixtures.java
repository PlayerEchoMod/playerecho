package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

public final class RosterFixtures {
    private RosterFixtures() {}

    public static String fresh(Predicate<String> taken, String id, Rng rng) {
        return NameRules.fresh(taken, NameRules.get(id), rng);
    }

    public static UnitSpec resolve(Players.Player p, Players.Entries entries, Predicate<String> taken, Predicate<String> worn) {
        return Players.resolve(p, entries, taken, worn, Difficulty.current());
    }

    public static boolean nothing(SquadOps.Fill subject) {
        return subject.spawned == 0 && subject.pulled == 0 && subject.assigned.isEmpty() && subject.rows.shortages().isEmpty() && !subject.gaps() && subject.error == null;
    }

    public static List<String> rosterProblems() {
        List<String> out = new java.util.ArrayList<>();
        java.util.Set<String> builtin = new java.util.HashSet<>(Kits.allBuiltinIds());
        for (String faction : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds())
            for (String eraId : EquipmentFixtures.eraIds(faction)) {
                FactionDefs.Era era = FactionDefs.era(faction, eraId);
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (String key : era.personKits()) {
                    String where = faction + "·" + eraId + " 的 " + key;
                    if (!builtin.contains(key)) out.add(where + "：没有这套内置 kit");
                    else {
                        var category = Kits.builtinLabel(key).category();
                        if (category != Kits.Category.FREAK && category != Kits.Category.PERSON) out.add(where + "：不是人物类 kit");
                    }
                    String person = FactionDefs.rosterPerson(faction, key);
                    if (person == null || SquadPersons.byId(person) == null) out.add(where + "：对不上人物表里的人物");
                    else if (!seen.add(person)) out.add(where + "：" + person + " 在这段时期的名单里出现了不止一次");
                }
                for (String person : era.persons()) if (SquadPersons.byId(person) == null) out.add(faction + "·" + eraId + " 的 " + person + "：人物表里没有");
            }
        return out;
    }

    public static String key(SquadPersons.Person subject) {
        return subject.name().toLowerCase(Locale.ROOT);
    }

    public static int filled(Squad sq, SquadTemplates.Roster r) { return SquadTemplates.coverage(sq, r).filled(); }

    public static SquadTemplates.Template of(JsonElement e) {
        return SquadTemplates.Template.of(e, SquadTemplates.KEY);
    }

    public static SquadTemplates.Template with(SquadTemplates.Template subject, UnitRank r, int n) {
        Position row = Position.editRow(subject.positions(), Position.troop(r.key, 0));
        return subject.update(row.count(n));
    }

    private static List<String> habitKeys;

    public static synchronized List<String> habitKeys() {
        if (habitKeys == null) {
            try (var in = Styles.class.getResourceAsStream("/fakesoldiers/style_habits.json")) {
                List<String> keys = new ArrayList<>();
                for (JsonElement e : JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("habits"))
                    keys.add(e.getAsString());
                habitKeys = List.copyOf(keys);
            } catch (Exception e) {
                throw new IllegalStateException("style_habits.json", e);
            }
        }
        return habitKeys;
    }

    public static ResolvedProfile tree(Styles.Resolved subject) {
        ResolvedProfile rp = Roster.resolved(subject.profile());
        JsonObject o = overlay(subject);
        return o == null ? rp : rp.withOverlay(o);
    }

    public static JsonObject overlay(Styles.Resolved style) {
        return ResolvedProfile.mulOverlay(style.prefs());
    }
}
