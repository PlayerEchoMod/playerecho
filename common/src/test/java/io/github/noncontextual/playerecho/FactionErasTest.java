package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FactionErasTest {
    @Test void eraMatrixComesFromFactionData() {
        var jamato = FactionDefs.era("null", "jamato");
        var spoke = FactionDefs.era("null", "spoke");
        assertFalse(jamato.hasRank("wraith"));
        assertFalse(jamato.hasPerson("slicee"));
        assertTrue(jamato.hasPerson("underscore"));
        assertEquals(java.util.List.of("netherGate"), jamato.features());
        assertEquals("null:general.jamato", jamato.roster().get("general"));
        assertEquals("jamato", EquipmentFixtures.eraForLeader("null:JamatoP"));
        for (var feature : FactionDefs.Feature.values()) {
            assertTrue(spoke.has(feature));
            assertEquals(feature == FactionDefs.Feature.NETHER_GATE, jamato.has(feature));
        }
        assertEquals("spoke", FactionDefs.era("null", "old-unknown-value").id());
    }
}
