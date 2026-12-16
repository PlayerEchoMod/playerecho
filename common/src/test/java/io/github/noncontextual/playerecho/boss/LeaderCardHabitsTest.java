package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.brain.data.Difficulty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** generation_1206 G4.5：首领习惯从编成搬到首领卡 (id, 时期)；搬前搬后同一首领抽出的习惯表逐项相同 */
class LeaderCardHabitsTest {
    private static final long[] SEEDS = {1, 41, 90210, 7_000_003};

    @AfterEach
    void restore() {
        Difficulty.set(Difficulty.DEFAULT);
    }

    @Test void leadersUseCatalogStyleRatherThanTheEquippedKit() {
        for (var template : FactionTemplateLoader.builtins()) for (var squad : template.squads()) {
            if (squad.commander() == null) continue;
            String ref = squad.commander().value().bot();
            var a = io.github.noncontextual.playerecho.army.EntryFixtures.preset(ref, null, null, null, 2);
            var b = io.github.noncontextual.playerecho.army.EntryFixtures.preset(ref, null, "null:soldier", null, 2);
            assertEquals(a.habits(), b.habits());
            assertEquals(a.prefs(), b.prefs());
            assertEquals(a.actions(), b.actions());
            assertEquals(a.proficiency(), b.proficiency());
        }
    }

    @Test
    void builtinTemplatesHoldNoLeaderHabits() {
        for (String id : new String[]{"ashswagg", "clownpierce", "flamefrags", "jamatop", "lettucek", "saparata", "spokeishere", "wemmbu"})
            assertNotNull(FactionTemplateLoader.builtin(id), id + " parses without leader habits");
    }
}
