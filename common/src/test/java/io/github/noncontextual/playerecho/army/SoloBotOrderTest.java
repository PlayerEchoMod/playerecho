package io.github.noncontextual.playerecho.army;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoloBotOrderTest {
    @Test
    void soloArmyOrdersDoNotRequireWorldSave() {
        LeaderArmy solo = LeaderArmy.solo("onesen_test_bot");
        try {
            Squad sq = solo.squads[1];
            assertFalse(LeaderDispatcher.needsWorldSave(List.of(sq)));
            LeaderArmy nul = LeaderArmy.nul();
            assertTrue(LeaderDispatcher.needsWorldSave(List.of(nul.squads[1])));
            assertTrue(LeaderDispatcher.needsWorldSave(List.of(sq, nul.squads[1])));
        } finally {
            LeaderArmy.dropSolo("onesen_test_bot");
        }
    }
}
