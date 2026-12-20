package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.WorldState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 领袖是军队的属性（ontology §7，取代 design/army_model.md S1.3 的时期）：每支军队各读各存，缺省 = 军队文件里的第一位领袖，没有军队文件的军队按 NULL 的内容 */
class ArmyEraTest {
    @AfterEach
    void restore() {
        WorldState.root().remove(LeaderArmy.PRESET_KEY);
        LeaderArmy.clearAll();
    }

    @Test void theNullArmyReadsAndWritesTheRootKey() {
        LeaderArmy nul = LeaderArmy.nul();
        assertEquals("spokeishere", nul.preset().id(), "nothing saved = the first leader in the army file");
        assertEquals("null", nul.preset().faction());
        WorldState.root().addProperty(LeaderArmy.PRESET_KEY, "spokeishere");
        assertEquals("spokeishere", nul.preset().id());
        WorldState.root().addProperty(LeaderArmy.PRESET_KEY, "jamatop");
        assertSame(nul.preset(), LeaderArmy.nullPreset(), "entry points without an army in hand ask the NULL army");
        assertFalse(nul.setPreset("jamatop"), "already this leader and saved: nothing to do");
        assertTrue(nul.setPreset("spokeishere"));
        assertEquals("spokeishere", WorldState.root().get(LeaderArmy.PRESET_KEY).getAsString());
        assertFalse(nul.file.json().has("preset"), "the NULL army's leader is not duplicated under leaderOrders");
        WorldState.root().remove(LeaderArmy.PRESET_KEY);
        assertTrue(nul.setPreset("spokeishere"), "the default leader is written the first time it is chosen explicitly");
    }

    @Test void anotherArmyKeepsItsOwnLeader() {
        LeaderArmy nul = LeaderArmy.nul(), other = LeaderArmy.of("gt_era_unit");
        WorldState.root().addProperty(LeaderArmy.PRESET_KEY, "jamatop");
        assertEquals("spokeishere", other.preset().id(), "control: the NULL army's leader is not this army's");
        assertEquals("null", other.preset().faction(), "an army id without an army file takes the NULL content");
        assertFalse(other.file.json().has("preset"), "nothing is written while the leader is the default");
        assertTrue(other.setPreset("jamatop"));
        assertFalse(other.setPreset("jamatop"));
        WorldState.root().addProperty(LeaderArmy.PRESET_KEY, "spokeishere");
        assertEquals("jamatop", other.preset().id());
        assertEquals("spokeishere", nul.preset().id(), "control: and the other way round");
        var saved = other.file.json();
        assertEquals("jamatop", saved.get("preset").getAsString());
        assertTrue(other.setPreset("spokeishere"));
        other.file.read(saved);
        assertEquals("jamatop", other.preset().id(), "the leader survives a write / read of the army record");
        saved.remove("preset");
        other.file.read(saved);
        assertEquals("spokeishere", other.preset().id(), "a record without the key = the default leader");
    }

    @Test void leaderLookupFallsBackByData() {
        assertEquals("spokeishere", FactionDefs.leader("null", null).id());
        assertEquals("spokeishere", FactionDefs.leader("null", "old-unknown-value").id());
        assertEquals("jamatop", FactionDefs.leader("gt_no_such_file", "jamatop").id());
        assertSame(FactionDefs.leader("null", "jamatop"), FactionDefs.leader("gt_no_such_file", "jamatop"));
    }

    @Test void leaderKitNamesItsArmyAndLeader() {
        var jamato = FactionDefs.leaderKitOwner("person:JamatoP.null_leader");
        assertEquals("null", jamato.faction());
        assertEquals("jamatop", jamato.id());
        assertEquals("spokeishere", FactionDefs.leaderKitOwner("person:SpokeIsHere.null_leader").id());
        assertNull(FactionDefs.leaderKitOwner("troop:null_soldier.spoke"));
        assertEquals("jamatop", EquipmentFixtures.eraForLeader("person:JamatoP.null_leader"), "the NULL-only lookup agrees");
    }

    @Test void theActiveLeaderDrivesBothPanels() {
        var army = LeaderArmy.nul();
        var before = Roster.of(army, null);
        var wraiths = before.kinds().stream().filter(Roster.Kind::wraith).toList();
        assertEquals(java.util.List.of("wraith", "wraith_spear", "wraith_cart"), wraiths.stream().map(Roster.Kind::key).toList());
        for (var rank : wraiths) assertNotNull(TroopFixture.bot(army.preset(), rank.key()));
        assertEquals("troop:null_soldier.spoke", TroopFixture.kit(army.preset(), "soldier"));
        var sections = StrikePanel.sections(java.util.List.of(army));
        assertEquals(2, java.util.Arrays.stream(StrikePanel.genLayout(sections, null)).filter(c -> c == StrikePanel.Control.RANK).count());
        assertEquals(2, java.util.Arrays.stream(StrikePanel.templateLayout(army, null)).filter(c -> c == StrikePanel.Control.TPL_RANK).count());

        assertTrue(army.setPreset("jamatop"));
        var after = Roster.of(army, null);
        assertTrue(after.kinds().stream().noneMatch(Roster.Kind::wraith));
        assertEquals("troop:null_soldier.jamato", TroopFixture.kit(army.preset(), "soldier"));
        assertNull(TroopFixture.bot(army.preset(), "wraith_spear"));
        assertTrue(java.util.Arrays.stream(StrikePanel.genLayout(sections, null)).noneMatch(c -> c == StrikePanel.Control.WRAITHS || c == StrikePanel.Control.RANK));
        assertTrue(java.util.Arrays.stream(StrikePanel.templateLayout(army, null)).noneMatch(c -> c == StrikePanel.Control.TPL_WRAITHS || c == StrikePanel.Control.TPL_RANK));
    }

    @Test void checksTakeTheLeaderTheyAreAskedAbout() {
        var spoke = FactionDefs.leader("null", "spokeishere");
        var jamato = FactionDefs.leader("null", "jamatop");
        assertTrue(TroopFixture.inEra(TroopFixture.WRAITH, spoke));
        assertFalse(TroopFixture.inEra(TroopFixture.WRAITH, jamato));
        assertTrue(spoke.hasPerson("slicee"));
        assertFalse(jamato.hasPerson("slicee"));
        assertNull(io.github.noncontextual.playerecho.kits.Abilities.token(spoke).refusal(io.github.noncontextual.playerecho.kits.Abilities.HORN));
        assertNull(io.github.noncontextual.playerecho.kits.Abilities.token(jamato).refusal(io.github.noncontextual.playerecho.kits.Abilities.HORN));
        WorldState.root().addProperty(LeaderArmy.PRESET_KEY, "jamatop");
        assertFalse(TroopFixture.inEra(TroopFixture.WRAITH, LeaderArmy.nullPreset()));
        assertFalse(LeaderArmy.nullPreset().hasPerson("slicee"));
        WorldState.root().remove(LeaderArmy.PRESET_KEY);
        assertTrue(TroopFixture.inEra(TroopFixture.WRAITH, LeaderArmy.nullPreset()));
        assertTrue(LeaderArmy.nullPreset().hasPerson("slicee"));
    }
}
