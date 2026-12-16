package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 首领 NULL 图腾爆后谁留下（TODO 4zac，作者 11-07：Wraith 同 _slicee）：voidAll 的在线与待召唤共用 UnitSpec.survivesToken(LeaderArmy.ROOT_KEYED, rank, spec) */
class NullTotemSurvivalTest {
    @Test void onlyWraithAmongGenericRanksSurvives() {
        for (UnitRank rank : NullArmy.Rank.values())
            assertEquals(rank.wraith(), io.github.noncontextual.playerecho.unit.Placement.of(io.github.noncontextual.playerecho.unit.Position.troop(rank.key, 1), null, null, null, false).survivesToken(LeaderArmy.ROOT_KEYED), rank.key);
    }

    @Test void specifiedUnitsFollowTheirSpecification() {
        // persons and independent fighters are spawned with rank COMMANDER (NullArmy.spawnPerson / spawnFighter)
        assertTrue(SquadPersons.SLICEE.placement().survivesToken(LeaderArmy.ROOT_KEYED));
        assertTrue(UnitFixtures.solo(io.github.noncontextual.playerecho.army.EntryFixtures.preset("preset:person:_slicee", "Mace_1", null, null, 2)).placement().survivesToken(LeaderArmy.ROOT_KEYED));
        assertFalse(SquadPersons.UNDERSCORE.placement().survivesToken(LeaderArmy.ROOT_KEYED));
        assertFalse(SquadPersons.UNDERSCORE.placement().survivesToken(LeaderArmy.ROOT_KEYED), "a specification decides, not the rank it borrows");
    }
}
