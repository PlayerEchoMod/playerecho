package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.TotemRecall;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TotemRecallTest {
    @Test void onlyNullUnitsCanUseRecall() {
        assertTrue(TotemRecall.eligible(NullArmy.Rank.SOLDIER, io.github.noncontextual.playerecho.unit.Placement.of(io.github.noncontextual.playerecho.unit.Position.troop("soldier", 1), null, null, null, false), "null"));
        assertTrue(TotemRecall.eligible(NullArmy.Rank.GENERAL, io.github.noncontextual.playerecho.unit.Placement.of(io.github.noncontextual.playerecho.unit.Position.troop("general", 1), null, null, null, false), "null"));
        assertTrue(TotemRecall.eligible(NullArmy.Rank.COMMANDER, io.github.noncontextual.playerecho.unit.Placement.of(io.github.noncontextual.playerecho.unit.Position.troop("commander", 1), null, null, null, false), "null"));
        assertTrue(TotemRecall.eligible(NullArmy.Rank.COMMANDER, SquadPersons.UNDERSCORE.placement(), "null"));
        assertFalse(TotemRecall.eligible(NullArmy.Rank.WRAITH, io.github.noncontextual.playerecho.unit.Placement.of(io.github.noncontextual.playerecho.unit.Position.troop("wraith", 1), null, null, null, false), "null"));
        assertFalse(TotemRecall.eligible(NullArmy.Rank.COMMANDER, SquadPersons.SLICEE.placement(), "null"));
        assertFalse(TotemRecall.eligible(NullArmy.Rank.COMMANDER, UnitFixtures.solo(io.github.noncontextual.playerecho.army.EntryFixtures.preset("preset:person:_slicee", "Mace_1", null, null, 2)).placement(), "null"));
    }
}
