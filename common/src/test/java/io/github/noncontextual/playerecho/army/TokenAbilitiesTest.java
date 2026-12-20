package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** ontology §5：信物开着的能力由能力表统一回答；自建 / 召唤模板指定的信物能力（Abilities.Grant）覆盖时期的凋零炮、TNT、生物轨道炮等 */
class TokenAbilitiesTest {
    @org.junit.jupiter.api.AfterEach void clearArmies() {
        LeaderArmy.clearAll();
    }

    @Test void customLeaderAndPlayerShareTheSamePermissionsAndCooldowns() {
        UUID owner = new UUID(17, 91);
        String id = FactionDefs.customArmy(owner);
        var grant = new Abilities.Grant(id, null, Set.of("mobOrbital", "wolfCannon"));
        for (String key : new String[]{id, FactionDefs.personalArmy(owner), FactionDefs.subordinateArmy(owner, "test")}) {
            var army = LeaderArmy.of(key);
            army.represent(grant);
            for (String skill : Abilities.SELECTABLE) {
                boolean expected = grant.selected().contains(skill);
                assertEquals(expected, LeaderArmy.offers(key, skill), key + " menu " + skill);
                assertEquals(expected, army.skillReady(skill, 10), key + " auto " + skill);
                assertEquals(expected, army.token().allows(skill), key + " direct " + skill);
            }
            assertFalse(TotemRecall.available(army));
            army.skillUsed("wolfCannon", 40);
            assertFalse(army.skillReady("wolfCannon", 39));
            assertTrue(army.skillReady("wolfCannon", 40));
            army.represent(new Abilities.Grant(id, null, Set.of()));
            assertFalse(army.token().allows("wolfCannon"));
            assertFalse(army.token().allows(Abilities.MOB_ORBITAL));
        }
    }

    @Test void grantsRoundTripThroughTheSave() {
        var army = LeaderArmy.of(FactionDefs.customArmy(new UUID(19, 93)));
        army.represent(new Abilities.Grant(army.faction, null, Set.of("tntMinecart", "orbitalCannon")));
        var root = new com.google.gson.JsonObject();
        LeaderArmy.store(root);
        LeaderArmy.clearAll();
        LeaderArmyFile.load(com.google.gson.JsonParser.parseString(root.toString()).getAsJsonObject());
        var back = LeaderArmy.byId(army.faction);
        assertTrue(back.token().allows("tntMinecart") && back.token().allows("orbitalCannon") && !back.token().allows("mobOrbital"));
    }

    @Test void representedEraControlsTheRecallExceptionWithoutANearbyBoss() {
        var player = LeaderArmy.of(FactionDefs.personalArmy(new UUID(18, 92)));
        player.represent(new Abilities.Grant(LeaderArmy.ROOT_KEYED, "spokeishere", Set.of()));
        assertFalse(TotemRecall.available(player));
        player.represent(new Abilities.Grant(LeaderArmy.ROOT_KEYED, "jamatop", Set.of()));
        assertTrue(TotemRecall.available(player));
    }

    @Test void builtInGrantUsesItsEraInsteadOfAllDevFeatures() {
        var era = io.github.noncontextual.playerecho.army.TroopFixture.era("null", null);
        var player = LeaderArmy.of(FactionDefs.personalArmy(new UUID(20, 94)));
        player.represent(new Abilities.Grant("null", era.id(), Set.of()));
        assertEquals(era.features().contains(Abilities.MOB_ORBITAL), player.token().allows("mobOrbital"));
        assertEquals(era.features().contains(Abilities.TNT_MINECART), player.token().allows("tntMinecart"));
        assertEquals(Abilities.factionAbilities("null").contains("witherCannon"), player.token().allows("witherCannon"));
    }

    @Test void tokenRefusalNamesTheEraAndHornFollowsTheFactionMenu() {
        var jamato = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato");
        assertTrue(Abilities.token(jamato).refusal(Abilities.MOB_ORBITAL).endsWith("：没有 " + Abilities.label(Abilities.MOB_ORBITAL)));
        assertNull(Abilities.token(jamato).refusal(Abilities.HORN), "号角不分时期");
        assertTrue(Abilities.recipe("hornRaid") && !Abilities.recipe("gate.reinforce") && !Abilities.recipe("netherGate"));
    }
}
