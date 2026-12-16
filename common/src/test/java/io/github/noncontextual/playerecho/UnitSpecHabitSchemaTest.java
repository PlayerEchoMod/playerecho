package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UnitSpecHabitSchemaTest {
    @Test void smokebombAuxiliaryUsesTheKitFamilyCartPreference() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var spec = Auxiliaries.byBot("preset:person:smokebomb_");
        assertNotNull(spec);
        var profile = UnitDraw.unit(reg, spec.profile(), Rng.seeded(41), 41).profile();
        String key = "style.tntCart";
        double ordinary = reg.skill("tntCart").tier("1").need("weight");
        assertTrue(profile.num(key, 0) <= ordinary);
        spec.applyHabits(profile);
        assertTrue(profile.num(key, Double.NaN) > ordinary);
    }

    @Test void realSpawnDrawAcceptsEveryUnderscoreOverrideWithoutChangingOtherUnits() throws Exception {
        var registry=ContentRegistry.load(ContentRegistry.classpath());
        for(String rank:new String[]{"soldier","general","commander","slicee"})
            assertEquals(0,registry.unit(ContentRegistry.NULL,rank).num("equipment.groundElytra",Double.NaN),rank);
        for(long seed:new long[]{1,41,90210}) {
            var character=UnitDraw.unit(registry,SquadPersons.UNDERSCORE.profile(),Rng.seeded(seed),seed).profile();
            var ordinary=UnitDraw.unit(registry,SquadPersons.UNDERSCORE.profile(),Rng.seeded(seed),seed).profile();
            assertEquals(0,character.num("equipment.groundElytra",Double.NaN));
            // The same validated per-life override call as BotUnit's constructor, using the actual specification.
            assertDoesNotThrow(()->SquadPersons.UNDERSCORE.habits().forEach((key,value)->character.override(key,((Number) value).doubleValue())));
            SquadPersons.UNDERSCORE.habits().forEach((key,value)->assertEquals(((Number) value).doubleValue(),character.num(key,Double.NaN),key));
            assertEquals(1,character.num("equipment.groundElytra",Double.NaN));
            assertEquals(0,ordinary.num("equipment.groundElytra",Double.NaN),"another life must retain the numeric zero default");
            assertEquals(0,registry.unit(ContentRegistry.NULL,"commander","spoke").num("equipment.groundElytra",Double.NaN),"overriding one life must not change registry defaults");
        }
    }

    @Test void underscoreAlreadyUsesCommanderCombatTrainingAndKeepsItsOwnMovementIdentity() throws Exception {
        assertEquals("null/spoke/commander", SquadPersons.UNDERSCORE.profile());
        assertEquals("person:_________", SquadPersons.UNDERSCORE.kit());
        assertEquals(java.util.Map.of("travel.preferFlight", 1.0, "travel.windLaunch", .85, "equipment.groundElytra", 1.0, "home.base", 2.0, "home.extra", .5), SquadPersons.UNDERSCORE.habits());
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        for (long seed : new long[]{1, 41, 90210}) {
            var role = UnitDraw.unit(reg, SquadPersons.UNDERSCORE.profile(), Rng.seeded(seed), seed);
            var commander = UnitDraw.unit(reg, "null/spoke/commander", Rng.seeded(seed), seed);
            SquadPersons.UNDERSCORE.habits().forEach((key, value) -> role.profile().override(key, ((Number) value).doubleValue()));
            assertEquals(commander.drawn(), role.drawn());
            assertEquals(commander.profile().habitTree().get("tier"), role.profile().habitTree().get("tier"));
            assertEquals(commander.profile().prefs("maceOpener", java.util.Map.of()), role.profile().prefs("maceOpener", java.util.Map.of()));
            assertEquals(commander.profile().habitTree().get("mace"), role.profile().habitTree().get("mace"));
            assertEquals(0, role.profile().num("invisibility.renew", -1));
            SquadPersons.UNDERSCORE.habits().forEach((key, value) -> assertEquals(((Number) value).doubleValue(), role.profile().num(key, Double.NaN), key));
        }
    }

    @Test void allBossSpecsAcceptEveryHabitOverride() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        for (var template : io.github.noncontextual.playerecho.boss.FactionTemplateLoader.builtins())
            for (var squad : template.squads()) {
                if (squad.commander() == null) continue;
                var spec = io.github.noncontextual.playerecho.army.EntryFixtures.preset(squad.commander().value().bot(), null, null, null, 2);
                var drawn = UnitDraw.unit(reg, spec.profile(), Rng.seeded(41), 41).profile();
                assertDoesNotThrow(() -> spec.applyHabits(drawn));
            }
    }
}
