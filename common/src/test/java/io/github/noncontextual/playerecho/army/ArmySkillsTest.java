package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ArmySkillsTest {
    @org.junit.jupiter.api.AfterEach void clearArmies() {
        LeaderArmy.clearAll();
    }

    @Test void customLeaderAndPlayerShareTheSamePermissionsAndCooldowns() {
        UUID owner = new UUID(17, 91);
        String id = FactionDefs.customArmy(owner);
        var role = new ArmySkills(id, null, Set.of("mobOrbital", "wolfCannon"));
        assertEquals(role, ArmySkills.read(role.save()));
        for (String key : new String[]{id, FactionDefs.personalArmy(owner), FactionDefs.subordinateArmy(owner, "test")}) {
            var army = LeaderArmy.of(key);
            army.represent(role);
            for (String skill : ArmySkills.OPTIONS) {
                boolean expected = role.selected().contains(skill);
                assertEquals(expected, LeaderArmy.declaresSkill(key, skill), key + " menu " + skill);
                assertEquals(expected, army.skillReady(skill, 10), key + " auto " + skill);
                assertEquals(expected, army.allowsSkill(skill), key + " direct " + skill);
            }
            assertTrue(army.era().has(FactionDefs.Feature.MOB_ORBITAL));
            assertFalse(army.era().has(FactionDefs.Feature.TNT_MINECART));
            assertFalse(TotemRecall.available(army));
            army.skillUsed("wolfCannon", 40);
            assertFalse(army.skillReady("wolfCannon", 39));
            assertTrue(army.skillReady("wolfCannon", 40));
            army.represent(new ArmySkills(id, null, Set.of()));
            assertFalse(army.allowsSkill("wolfCannon"));
            assertFalse(army.era().has(FactionDefs.Feature.MOB_ORBITAL));
        }
    }

    @Test void representedEraControlsTheRecallExceptionWithoutANearbyBoss() {
        var player = LeaderArmy.of(FactionDefs.personalArmy(new UUID(18, 92)));
        player.represent(new ArmySkills(LeaderArmy.ROOT_KEYED, "spoke", Set.of()));
        assertFalse(TotemRecall.available(player));
        player.represent(new ArmySkills(LeaderArmy.ROOT_KEYED, "jamato", Set.of()));
        assertTrue(TotemRecall.available(player));
    }

    @Test void builtInRoleUsesItsEraInsteadOfAllDevFeatures() {
        var era = FactionDefs.era("null", null);
        var role = new ArmySkills("null", era.id(), Set.of());
        assertEquals(era.has(FactionDefs.Feature.MOB_ORBITAL), role.allows("mobOrbital"));
        assertEquals(era.has(FactionDefs.Feature.TNT_MINECART), role.allows("tntMinecart"));
        assertEquals(FactionDefs.ability("null", "witherCannon"), role.allows("witherCannon"));
    }
}
