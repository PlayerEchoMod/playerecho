package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.move.NavGeometry;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** W5-MACE-1：锤兵追击放开改地形后，军 / 编队的地形权限仍一票否决 */
class MaceChaseEditsTest {
    @AfterEach
    void clean() { LeaderArmy.clearAll(); OrderFixtures.reset(); }

    @Test
    void squadTerrainOffStillVetoesAMaceChaseWithoutFlight() {
        var c = new CommandLayer(0, new CommandLayer.Home(5, .4, .6, 60, 0), Rng.seeded(71));
        c.flightPreference(false, false, false, false);
        boolean edits = c.groundEdits();
        assertTrue(edits);
        var army = LeaderArmy.nul();
        army.members.put("mace", 3);
        int open = NavGeometry.permissions(LeaderArmy.digAllowed("mace"), LeaderArmy.placeAllowed("mace"));
        assertTrue(NavGeometry.editAllowed(edits, open, true));
        army.squadDig.put(3, false);
        army.squadPlace.put(3, false);
        int shut = NavGeometry.permissions(LeaderArmy.digAllowed("mace"), LeaderArmy.placeAllowed("mace"));
        assertEquals(0, shut);
        assertFalse(NavGeometry.editAllowed(edits, shut, true));
        army.squadPlace.put(3, true);
        assertTrue(NavGeometry.editAllowed(edits, NavGeometry.permissions(LeaderArmy.digAllowed("mace"), LeaderArmy.placeAllowed("mace")), true), "place only is still a terrain edit");
        c.flightPreference(true, true, true, true);
        assertFalse(NavGeometry.editAllowed(c.groundEdits(), open, true), "flight chosen by M0");
    }
}
