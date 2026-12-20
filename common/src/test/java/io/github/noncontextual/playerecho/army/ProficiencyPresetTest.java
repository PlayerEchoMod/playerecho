package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProficiencyPresetTest {
    @Test void personalReferencesResolveAndExplicitLevelsSurvive() {
        var levels = PresetCatalog.proficiencies();
        assertTrue(levels.keySet().stream().noneMatch(k -> k.startsWith("preset:pvp:")));
        PresetCatalog.bots().forEach((id, bot) -> {
            assertTrue(levels.containsKey(bot.proficiencyRef().id()), id);
            if (bot.proficiencyRef().id().startsWith("preset:person:"))
                assertTrue(id.equals(bot.proficiencyRef().id()) || id.startsWith(bot.proficiencyRef().id() + "."), id);
        });
        assertEquals("preset:person:Swight", PresetCatalog.bots().get("preset:person:Swight.diamondkit").proficiencyRef().id());
        var ash = levels.get("preset:person:Ashswagg");
        assertArrayEquals(new double[]{0, 0, 0, 0.5, 0, 0.5}, Proficiencies.levelOdds(ash.base(), null));
        assertEquals(2.0, Proficiencies.custom(ash, new Proficiencies.Seat(3), Rng.seeded(1)).get("tier.base"));
    }

    @Test void missingLevelDefaultsToStrongestWithoutPinningExplicitChoices() {
        var fresh = new Proficiencies.Proficiency("fresh", null, null, 0, null);
        var options = new SoloBots.Options(null, null, null, null, null, null, 0, null, null);
        var bot = BotSelection.select(null, options, "Test", Players.DEFAULT_BOT);
        var soldier = Players.Entries.NONE.proficiency(bot.proficiency());
        for (var p : java.util.List.of(fresh, soldier)) {
            assertEquals(new JsonPrimitive(1), p.base());
            assertEquals(3.0, Proficiencies.custom(p, new Proficiencies.Seat(bot.tier()), Rng.seeded(1)).get("tier.base"));
        }
    }
}
