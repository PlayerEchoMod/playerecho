package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import com.google.gson.JsonObject;

import io.github.noncontextual.playerecho.brain.data.PerRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.github.noncontextual.playerecho.kits.FactionDefs.child;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.integerOr;
import static io.github.noncontextual.playerecho.kits.FactionDefs.strings;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.stringOr;

/** Gate cadence and pair timing from deploy.gate. */
public record GateRules(List<StrikeSettings.Deploy> cadences, StrikeSettings.Deploy def, int pairGap, int pairWait, int pairStep) {
    public static final GateRules DEFAULT = new GateRules(List.of(StrikeSettings.Deploy.values()), StrikeSettings.Deploy.BATCH, 20, 60, 2);

    private static final PerRegistry<Map<String, GateRules>> GATES = new PerRegistry<>(registry -> new HashMap<>());

    public static synchronized GateRules forFaction(String faction) {
        return GATES.get().computeIfAbsent(faction, GateRules::readGate);
    }

    private static GateRules readGate(String faction) {
        JsonObject g = child(FactionDefs.configuredDeployment(faction), "gate");
        if (g == null) return GateRules.DEFAULT;
        List<StrikeSettings.Deploy> cadences = new java.util.ArrayList<>();
        for (String id : strings(g, "cadences")) for (StrikeSettings.Deploy d : StrikeSettings.Deploy.values()) if (d.id().equals(id) && !cadences.contains(d)) cadences.add(d);
        if (cadences.isEmpty()) cadences.addAll(GateRules.DEFAULT.cadences());
        StrikeSettings.Deploy def = cadences.get(0);
        for (StrikeSettings.Deploy d : cadences) if (d.id().equals(stringOr(g, "default", ""))) def = d;
        int gap = Math.clamp(integerOr(g, "pairGap", GateRules.DEFAULT.pairGap()), 1, 200);
        return new GateRules(List.copyOf(cadences), def, gap, Math.clamp(integerOr(g, "pairWait", GateRules.DEFAULT.pairWait()), gap, 600), Math.clamp(integerOr(g, "pairStep", GateRules.DEFAULT.pairStep()), 0, 4));
    }

    StrikeSettings.Deploy effective(StrikeSettings.Deploy wanted) {
        return cadences.contains(wanted) ? wanted : def;
    }
}
