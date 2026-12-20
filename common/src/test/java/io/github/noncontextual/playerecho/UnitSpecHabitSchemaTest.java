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
        var spec = Auxiliaries.byBot("preset:person:smokebomb_.base");
        assertNotNull(spec);
        var profile = UnitDraw.draw(reg, io.github.noncontextual.playerecho.army.PresetCatalog.drawProfile(spec.profile()), Rng.seeded(41), 41, java.util.Map.of()).profile();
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
            var character=UnitDraw.draw(registry, io.github.noncontextual.playerecho.army.PresetCatalog.drawProfile(SquadPersons.byId("underscore").spec().profile()), Rng.seeded(seed), seed, java.util.Map.of()).profile();
            var ordinary=UnitDraw.draw(registry, io.github.noncontextual.playerecho.army.PresetCatalog.drawProfile(SquadPersons.byId("underscore").spec().profile()), Rng.seeded(seed), seed, java.util.Map.of()).profile();
            assertEquals(0,character.num("equipment.groundElytra",Double.NaN));
            // The same validated per-life override call as BotUnit's constructor, using the actual specification.
            assertDoesNotThrow(()->SquadPersons.byId("underscore").spec().habits().forEach((key,value)->character.override(key,((Number) value).doubleValue())));
            SquadPersons.byId("underscore").spec().habits().forEach((key,value)->assertEquals(((Number) value).doubleValue(),character.num(key,Double.NaN),key));
            assertEquals(1,character.num("equipment.groundElytra",Double.NaN));
            assertEquals(0,ordinary.num("equipment.groundElytra",Double.NaN),"another life must retain the numeric zero default");
            assertEquals(0,registry.unit(ContentRegistry.NULL,"commander","spoke").num("equipment.groundElytra",Double.NaN),"overriding one life must not change registry defaults");
        }
    }

    @Test void underscoreAlreadyUsesCommanderCombatTrainingAndKeepsItsOwnMovementIdentity() throws Exception {
        assertEquals("preset:person:underscore", SquadPersons.byId("underscore").spec().profile());
        assertEquals("person:underscore.null", SquadPersons.byId("underscore").spec().kit());
        assertEquals(java.util.Map.of("travel.preferFlight", 1.0, "travel.windLaunch", .85, "equipment.groundElytra", 1.0, "home.base", 2.0, "home.extra", .5), SquadPersons.byId("underscore").spec().habits());
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        // 档位归熟练度（ontology §8 第 1 步）：同实际出兵，两边钉同一份熟练度的档，打法自带的层不带兵种的 tier / tierAll
        var pins = io.github.noncontextual.playerecho.army.Proficiencies.pinsAt(3, io.github.noncontextual.playerecho.army.PresetCatalog.proficiencies().get("preset:troop:null_commander"));
        for (long seed : new long[]{1, 41, 90210}) {
            var role = UnitDraw.draw(reg, io.github.noncontextual.playerecho.army.PresetCatalog.drawProfile(SquadPersons.byId("underscore").spec().profile()), Rng.seeded(seed), seed, pins);
            var commander = UnitDraw.draw(reg, ContentRegistry.NULL, "commander", "spoke", Rng.seeded(seed), seed, pins);
            SquadPersons.byId("underscore").spec().habits().forEach((key, value) -> role.profile().override(key, ((Number) value).doubleValue()));
            assertEquals(commander.drawn(), role.drawn());
            assertEquals(commander.profile().habitTree().get("tier"), role.profile().habitTree().get("tier"));
            assertEquals(commander.profile().prefs("maceOpener", java.util.Map.of()), role.profile().prefs("maceOpener", java.util.Map.of()));
            assertEquals(commander.profile().habitTree().get("mace"), role.profile().habitTree().get("mace"));
            assertEquals(0, role.profile().num("invisibility.renew", -1));
            SquadPersons.byId("underscore").spec().habits().forEach((key, value) -> assertEquals(((Number) value).doubleValue(), role.profile().num(key, Double.NaN), key));
        }
    }

    @Test void allBossSpecsAcceptEveryHabitOverride() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        for (var template : io.github.noncontextual.playerecho.boss.FactionTemplateLoader.builtins())
            for (var squad : template.squads()) {
                if (squad.commander() == null) continue;
                var spec = io.github.noncontextual.playerecho.army.EntryFixtures.preset(squad.commander().value().bot(), null, null, null, 2);
                var drawn = UnitDraw.draw(reg, io.github.noncontextual.playerecho.army.PresetCatalog.drawProfile(spec.profile()), Rng.seeded(41), 41, java.util.Map.of()).profile();
                assertDoesNotThrow(() -> spec.applyHabits(drawn));
            }
    }
}
