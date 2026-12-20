package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.RosterFixtures;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.EntryFixtures;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 作者 11-20「名单说了算」（squad_templates.md §2.3）：阵营时期名单上的 kit 是那个阵营的人物，不在任何名单上的人物类 kit 是外援；标签只给人看 */
class FactionPersonsTest {
    @AfterEach
    void restore() {
        OrderFixtures.reset();
        LeaderArmy.clearAll();
        SquadTemplates.clear();
    }

    private static Set<String> auxiliaryNames() {
        return Auxiliaries.choices().stream().map(s -> s.name().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    @Test void lawCommandersUseThePersonProfileOutsideTheTroopRoster() {
        var lettuce = BossSummons.spec("lettucek");
        var row = lettuce.squad().commander();
        var leader = EntryFixtures.preset(row.value().bot(), null, null, null, 2).at(io.github.noncontextual.playerecho.army.Positions.placement(null, row, row.value().bot(), null, false));
        var profile = TroopFixture.execution("law", leader.placement());
        assertNull(profile, "a leader row is not a troop (ontology §1.3: the borrowed rank is gone)");
        assertEquals(EntryFixtures.preset(row.value().bot(), null, null, null, 2).profile(), leader.profile());
        for (var person : SquadPersons.of("law"))
            assertEquals(EntryFixtures.preset(person.spec().bot(), null, null, null, 2).profile(), person.spec().profile());
    }

    @Test void auxiliariesAreThePersonKitsOnNoRoster() {
        Set<String> aux = auxiliaryNames();
        for (String n : List.of("Leow0ok", "Lomedy", "Mapicc", "Marlowww", "Boosfer", "JamatoP", "FlameFrags", "Wemmbu", "LettuceK", "SpokeIsHere"))
            assertTrue(aux.contains(n.toLowerCase(Locale.ROOT)), n + " should be an auxiliary: " + aux);
        for (String n : List.of("SargeLAW", "Purpled", "OrionCat", "Morr0w", "SargeRaxby", "the_Oroboros", "Deputy_Ace", "TheG0DofWar",
                "FerreMC", "Mugm_", "4Blaze", "EmberRat", "TorrinTheTitan", "_slicee", "_________"))
            assertFalse(aux.contains(n.toLowerCase(Locale.ROOT)), n + " must not be an auxiliary: " + aux);
        for (UnitSpec spec : Auxiliaries.choices()) assertNull(SquadPersons.byName(spec.name()), spec.bot());
        assertEquals(21, Auxiliaries.choices().stream().filter(s -> Squad.accountSlot(s.name()) < 77).count());
    }

    @Test void rostersListKitKeysAndPassTheDataChecks() {
        assertEquals(List.of(), RosterFixtures.rosterProblems());
        assertEquals(List.of("person:slicee.null", "person:underscore.null"), io.github.noncontextual.playerecho.army.TroopFixture.personKits(io.github.noncontextual.playerecho.army.TroopFixture.era("null", "spoke")));
        assertEquals(List.of("person:underscore.null"), io.github.noncontextual.playerecho.army.TroopFixture.personKits(io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato")));
        assertEquals(List.of("slicee", "underscore"), io.github.noncontextual.playerecho.army.TroopFixture.era("null", "spoke").persons());
        assertEquals(List.of("underscore"), io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato").persons());
        assertEquals(8, io.github.noncontextual.playerecho.army.TroopFixture.personKits(io.github.noncontextual.playerecho.army.TroopFixture.era("law", null)).size());
        assertEquals(5, io.github.noncontextual.playerecho.army.TroopFixture.personKits(io.github.noncontextual.playerecho.army.TroopFixture.era("nether", null)).size());
        assertEquals("person:underscore.null", EquipmentFixtures.personKit(io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato"), "underscore"));
        assertNull(EquipmentFixtures.personKit(io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato"), "slicee"));
        var lawPersons = FactionDefs.persons("law").stream().collect(java.util.stream.Collectors.toMap(FactionDefs.PersonDef::bot, FactionDefs.PersonDef::id));
        assertEquals("Purpled", lawPersons.get("preset:person:Purpled.law"));
        assertFalse(lawPersons.containsKey("preset:person:Leow0ok.law_war"));
        // 标签只给人看：Leow0ok 标 BAT、SpokeIsHere 的 Law 决战 kit 标无，都只是显示
        assertEquals("BAT", Kits.builtinLabel("person:Leow0ok.law_war").faction());
        assertEquals("无", Kits.builtinLabel("person:SpokeIsHere.law_war").faction());
        assertEquals(List.of("slicee", "underscore"), SquadPersons.of("null").stream().map(SquadPersons.Person::id).toList());
    }

    @Test void nullPersonsComeFromTheFactionFileWithTheOldSpecs() {
        assertSame(SquadPersons.byId("slicee").spec(), SquadPersons.byId("slicee").spec());
        assertSame(SquadPersons.byId("underscore").spec(), SquadPersons.byId("underscore").spec());
        assertEquals("preset:person:slicee.null", SquadPersons.byId("slicee").spec().bot());
        assertTrue(SquadPersons.byId("underscore").spec().actions().contains("underscoreCannon"));
        assertEquals(java.util.Map.of("travel.preferFlight", 1.0, "travel.windLaunch", 0.85, "equipment.groundElytra", 1.0, "home.base", 2.0, "home.extra", 0.5),
                io.github.noncontextual.playerecho.army.PresetCatalog.styles().get("preset:person:underscore").habits(), "his habits are on his style");
        assertEquals(36, Squad.personPool("slicee"));
        assertEquals(37, Squad.personPool("underscore"));
        assertFalse(io.github.noncontextual.playerecho.army.PresetCatalog.bots().get(SquadPersons.byId("slicee").spec().bot()).traits().tokenBound());
        // 时期只决定招不招得到：JamatoP 时期没有 slicee，也不因此变成外援；SpokeIsHere 时期两名都在
        FactionDefs.Leader jamato = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato"), spoke = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "spoke");
        assertFalse(jamato.hasPerson("slicee"));
        assertTrue(jamato.hasPerson("underscore"));
        assertTrue(spoke.hasPerson("slicee") && spoke.hasPerson("underscore"));
        assertFalse(auxiliaryNames().contains("_slicee"));
    }

    @Test void newLawPersonsHaveTheirOwnSlotsAndOldAuxiliarySlotsRetire() {
        assertEquals(72, Squad.personPool("Purpled"));
        assertEquals(73, Squad.personPool("OrionCat"));
        assertEquals(74, Squad.personPool("Morr0w"));
        assertEquals("Morr0w", Squad.poolPerson(74).id());
        assertEquals(-1, Squad.auxiliaryPool("Purpled"));
        assertEquals(69, Squad.accountSlot("Purpled"));
        assertNull(Squad.auxiliaryAccount(69));
        assertFalse(Squad.isAuxiliaryPool(64) || Squad.isAuxiliaryPool(65) || Squad.isAuxiliaryPool(69));
        assertEquals(58, Squad.auxiliaryPool("LettuceK"));
        assertEquals(75, Squad.auxiliaryPool("SpokeIsHere"));
        assertEquals("SpokeIsHere", Squad.auxiliaryAccount(75));
        assertTrue(Squad.exists("law", 72) && !Squad.exists("null", 72) && !Squad.exists("law", 69) && !Squad.exists("null", 69));
        assertEquals(72, Squad.poolOf("law", "0Purpled"));
        assertEquals(-1, Squad.poolOf("law", "0aux:purpled"));
    }

    @Test void explicitBotIsIndependentOfPeriod() {
        var spoke = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "spoke");
        var jamato = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato");
        FactionDefs.Leader law = io.github.noncontextual.playerecho.army.TroopFixture.era("law", null);
        var row = Positions.named("underscore");
        assertEquals(row.bot(), row.bot());
        UnitSpec free = EntryFixtures.preset("preset:person:underscore.null", null, "person:_________.free", null, 2);
        assertFalse(Auxiliaries.visible(free, spoke));
        assertFalse(Auxiliaries.visible(free, jamato));
        assertTrue(Auxiliaries.visible(free, law));
        // slicee 不在 JamatoP 时期名单上：她的无阵营 kit 在 JamatoP 时期的 NULL 外援页照常出
        UnitSpec sliceeFree = EntryFixtures.preset("preset:person:slicee.null", null, "person:_slicee.free", null, 2);
        assertTrue(Auxiliaries.visible(sliceeFree, jamato));
        assertFalse(Auxiliaries.visible(sliceeFree, spoke));
        // 领袖本人：NULL·SpokeIsHere 不出 SpokeIsHere、NULL·JamatoP 不出 JamatoP、LAW·LettuceK 不出 LettuceK；别的时期照常出
        UnitSpec spokeAux = aux("person:SpokeIsHere.null_leader"), jp = aux("person:JamatoP.null_leader"), lettuce = aux("person:LettuceK.law_leader");
        FactionDefs.Leader realSpoke = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "spoke"), realJamato = io.github.noncontextual.playerecho.army.TroopFixture.era("null", "jamato");
        for (var bot : List.of(spokeAux, jp, lettuce))
            assertTrue(Auxiliaries.visible(bot, realSpoke) && Auxiliaries.visible(bot, realJamato) && Auxiliaries.visible(bot, law));
    }

    private static UnitSpec aux(String key) {
        return Auxiliaries.choices().stream().filter(s -> s.bot().equals("preset:" + key)).findFirst().orElseThrow();
    }

    @Test void kitCardsShowFactionAndPeriod() {
        assertEquals(List.of("阵营：BAT", "时期：Law 决战"), PanelFixtures.auxiliaryLines("person:Leow0ok.law_war").stream().map(PanelFixtures::text).toList());
        assertEquals(List.of("阵营：黑手党", "时期：Invisible Mafia 墓地守卫者"), PanelFixtures.auxiliaryLines("person:Marlowww.mafia").stream().map(PanelFixtures::text).toList());
        assertEquals(List.of("阵营：Cindercrest", "时期：Cindercrest 小队长"), PanelFixtures.auxiliaryLines("person:LettuceK.cinder_captain").stream().map(PanelFixtures::text).toList());
        assertEquals(List.of("阵营：无", "时期：被 Spoke 击败"), PanelFixtures.auxiliaryLines("person:JamatoP.defeated").stream().map(PanelFixtures::text).toList());
        assertEquals(List.of("阵营：无", "时期：Law 决战"), PanelFixtures.auxiliaryLines("person:SpokeIsHere.law_war").stream().map(PanelFixtures::text).toList());
        // 人物位只在同一人有多套 kit 时写时期
        assertEquals("时期：默认", Kits.periodLine("person:SargeLAW.law"));
        assertNull(Kits.periodLine("person:slicee.null"));
        assertEquals("时期：被 Spoke 击败", Kits.periodLine("person:JamatoP.defeated"));
        assertEquals("时期：Null 首领", Kits.periodLine("person:JamatoP.null_leader"));
        assertEquals("时期：JamatoP", Kits.periodLine("troop:null_soldier.jamato"));
        assertEquals("时期：SpokeIsHere", Kits.periodLine("troop:null_soldier.spoke"));
    }
}
