package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 玩家的熟练度钉了基础档：修正照加（design/player_layer_1213.md §4a）；评测台钉法不变 */
class TierPinsPlayerTest {
    @Test void wraithPinnedLowKeepsItsMaceSpecialty() {
        Map<String, Double> player = TierPins.playerHabits(ContentRegistry.NULL, null, "wraith", 1);
        Map<String, Double> bench = TierPins.tierHabits(ContentRegistry.NULL, null, "wraith", 1);
        assertEquals(1.0, player.get("tier.base"));
        assertEquals(1.0, bench.get("tier.maceSmash"), "bench pins every key to the tier");
        assertEquals(3.0, player.get("tier.maceSmash"), "Wraith maceSmash +2 on base 1");
        for (var e : bench.entrySet()) assertTrue(player.get(e.getKey()) >= e.getValue(), e.getKey());
    }

    @Test void generalsWholeBodyShiftIsACorrectionToo() {
        Map<String, Double> player = TierPins.playerHabits(ContentRegistry.NULL, null, "general", 1);
        Map<String, Double> bench = TierPins.tierHabits(ContentRegistry.NULL, null, "general", 1);
        assertEquals(1.0, player.get("tier.base"));
        for (var e : bench.entrySet()) assertTrue(player.get(e.getKey()) >= e.getValue(), e.getKey());
        assertTrue(player.entrySet().stream().anyMatch(e -> !e.getKey().equals("tier.base") && e.getValue() == 2.0), "general +1 on base 1");
    }
}
