package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SummonV2Test {
    @Test void bypassRequiresThePersonalArmysOwnerAndToken() {
        UUID owner = UUID.randomUUID();
        LeaderArmy army = LeaderArmy.of(FactionDefs.personalArmy(owner));
        try {
            assertTrue(Roster.forViewer(army, owner, true).unrestricted());
            assertFalse(Roster.forViewer(army, owner, false).unrestricted());
            assertFalse(Roster.forViewer(army, UUID.randomUUID(), true).unrestricted());
            assertFalse(Roster.of(army, null).unrestricted());
            assertFalse(Roster.forViewer(LeaderArmy.nul(), owner, true).unrestricted());
        } finally {
            LeaderArmy.removeArmy(army.faction);
        }
    }
}
