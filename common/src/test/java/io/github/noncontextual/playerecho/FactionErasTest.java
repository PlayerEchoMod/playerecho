package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 军队文件的领袖项（ontology §7，取代旧的时期表）：编制里有哪些兵与人物、开哪些只随领袖变的能力 */
class FactionErasTest {
    @Test void leaderPresetsComeFromArmyData() {
        var jamato = FactionDefs.leader("null", "jamatop");
        var spoke = FactionDefs.leader("null", "spokeishere");
        assertTrue(jamato.troops().stream().noneMatch(bot -> bot.startsWith("preset:troop:null_wraith")));
        assertFalse(jamato.hasPerson("slicee"));
        assertTrue(jamato.hasPerson("underscore"));
        assertEquals(java.util.List.of("netherGate"), jamato.features());
        assertTrue(jamato.troops().contains("preset:troop:null_general.jamato"));
        assertEquals("jamatop", EquipmentFixtures.eraForLeader("person:JamatoP.null_leader"));
        for (String feature : io.github.noncontextual.playerecho.kits.Abilities.PER_LEADER) {
            assertTrue(spoke.features().contains(feature));
            assertEquals(feature.equals(io.github.noncontextual.playerecho.kits.Abilities.NETHER_GATE), jamato.features().contains(feature));
        }
        assertEquals("spokeishere", FactionDefs.leader("null", "old-unknown-value").id());
    }
}
