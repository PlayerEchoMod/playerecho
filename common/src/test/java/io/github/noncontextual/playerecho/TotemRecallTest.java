package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.EntryFixtures;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.TotemRecall;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 滞留图腾看 Bot 的 totemRecall（ontology §6，取代「非 Wraith 兵种 / 不留存的人物」的推导） */
class TotemRecallTest {
    @Test void onlyNullUnitsCanUseRecall() {
        for (TroopFixture t : new TroopFixture[]{TroopFixture.SOLDIER, TroopFixture.GENERAL, TroopFixture.COMMANDER})
            assertTrue(TotemRecall.eligible(EntryFixtures.preset(t.bot, "Gtx", null, null, 2)), t.key);
        assertTrue(TotemRecall.eligible(SquadPersons.byId("underscore").spec()));
        assertFalse(TotemRecall.eligible(EntryFixtures.preset(TroopFixture.WRAITH.bot, "Gtx", null, null, 2)));
        assertFalse(TotemRecall.eligible(SquadPersons.byId("slicee").spec()));
        assertFalse(TotemRecall.eligible(UnitFixtures.solo(EntryFixtures.preset("preset:person:slicee.null", "Mace_1", null, null, 2))));
        assertFalse(TotemRecall.eligible(UnitFixtures.solo(SquadPersons.byId("underscore").spec())), "standalone spawns never recall");
    }
}
