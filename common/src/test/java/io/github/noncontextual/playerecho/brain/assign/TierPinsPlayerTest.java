package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Proficiencies;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 熟练度钉了基础档：修正照加（design/player_layer_1213.md §4a）；评测台钉法不变。修正来自 presets.json 展开后的熟练度行（ontology §8 第 1 步） */
class TierPinsPlayerTest {
    @Test void wraithPinnedLowKeepsItsMaceSpecialty() {
        Map<String, Double> player = Proficiencies.pinsAt(5, PresetCatalog.proficiencies().get("preset:troop:null_wraith"));
        Map<String, Double> bench = TierPins.tierHabits(1);
        assertEquals(1.0, player.get("tier.base"));
        assertEquals(1.0, bench.get("tier.maceSmash"), "bench pins every key to the tier");
        assertEquals(3.0, player.get("tier.maceSmash"), "Wraith maceSmash +2 on base 1");
        for (var e : bench.entrySet()) assertTrue(player.get(e.getKey()) >= e.getValue(), e.getKey());
    }

    @Test void generalsWholeBodyShiftIsACorrectionToo() {
        Map<String, Double> player = Proficiencies.pinsAt(5, PresetCatalog.proficiencies().get("preset:troop:null_general"));
        Map<String, Double> bench = TierPins.tierHabits(1);
        assertEquals(1.0, player.get("tier.base"));
        for (var e : bench.entrySet()) assertTrue(player.get(e.getKey()) >= e.getValue(), e.getKey());
        assertTrue(player.entrySet().stream().anyMatch(e -> !e.getKey().equals("tier.base") && e.getValue() == 2.0), "general +1 on base 1");
    }
}
