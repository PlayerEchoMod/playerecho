package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.kits.FactionDefs;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 军信物的能力取决于所代表的阵营。角色配方只决定何时使用已开放的能力。 */
public record ArmySkills(String source, String period, Set<String> selected) {
    public static final List<String> OPTIONS = List.of("witherCannon", "tntMinecart", "mobOrbital", "orbitalCannon", "wolfCannon");

    public ArmySkills {
        selected = Set.copyOf(selected);
    }

    public boolean allows(String key) {
        if (FactionDefs.customArmy(source)) return OPTIONS.contains(key) && selected.contains(key);
        return switch (key) {
            case "tntMinecart" -> FactionDefs.era(source, period).has(FactionDefs.Feature.TNT_MINECART);
            case "mobOrbital" -> FactionDefs.era(source, period).has(FactionDefs.Feature.MOB_ORBITAL);
            default -> FactionDefs.ability(source, key);
        };
    }

    FactionDefs.Era apply(FactionDefs.Era base) {
        var features = new ArrayList<>(base.features());
        for (var feature : List.of(FactionDefs.Feature.TNT_MINECART, FactionDefs.Feature.MOB_ORBITAL)) {
            if (!allows(feature.key)) features.remove(feature.key);
            else if (!features.contains(feature.key)) features.add(feature.key);
        }
        return new FactionDefs.Era(base.faction(), base.id(), base.label(), base.leaderKits(), base.roster(),
                base.personKits(), base.persons(), List.copyOf(features));
    }

    JsonObject save() {
        var obj = new JsonObject();
        obj.addProperty("source", source);
        if (period != null) obj.addProperty("period", period);
        var skills = new JsonArray();
        for (String key : OPTIONS) if (selected.contains(key)) skills.add(key);
        obj.add("skills", skills);
        return obj;
    }

    static ArmySkills read(JsonObject obj) {
        var keys = new java.util.HashSet<String>();
        if (obj.get("skills") instanceof JsonArray a)
            for (var e : a) if (e.isJsonPrimitive() && OPTIONS.contains(e.getAsString())) keys.add(e.getAsString());
        return new ArmySkills(obj.get("source").getAsString(), obj.has("period") ? obj.get("period").getAsString() : null, keys);
    }
}
