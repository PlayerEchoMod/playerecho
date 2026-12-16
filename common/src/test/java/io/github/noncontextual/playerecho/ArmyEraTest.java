package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.WorldState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 时期是军队的属性（design/army_model.md S1.3）：每支军队各读各存，缺省 = 阵营文件里的第一个时期，没有阵营文件的军队按 NULL 的内容 */
class ArmyEraTest {
    @AfterEach
    void restore() {
        WorldState.root().remove(LeaderArmy.ERA_KEY);
        LeaderArmy.clearAll();
    }

    @Test void theNullArmyReadsAndWritesTheExistingRootKey() {
        LeaderArmy nul = LeaderArmy.nul();
        assertEquals("spoke", nul.era().id(), "no saved era = the first era in the faction file");
        assertEquals("null", nul.era().faction());
        WorldState.root().addProperty(LeaderArmy.ERA_KEY, "jamato");
        assertEquals("jamato", nul.era().id(), "an existing save's nullEra is the NULL army's era, read live");
        assertSame(nul.era(), LeaderArmy.nullEra(), "entry points without an army in hand ask the NULL army");
        assertFalse(nul.setEra("jamato"), "already this era and saved: nothing to do");
        assertTrue(nul.setEra("spoke"));
        assertEquals("spoke", WorldState.root().get(LeaderArmy.ERA_KEY).getAsString(), "the save key and format do not change");
        assertFalse(nul.json().has("era"), "the NULL army's era is not duplicated under leaderOrders");
        WorldState.root().remove(LeaderArmy.ERA_KEY);
        assertTrue(nul.setEra("spoke"), "the default era is written the first time it is chosen explicitly");
    }

    @Test void anotherArmyKeepsItsOwnEra() {
        LeaderArmy nul = LeaderArmy.nul(), other = LeaderArmy.of("gt_era_unit");
        WorldState.root().addProperty(LeaderArmy.ERA_KEY, "jamato");
        assertEquals("spoke", other.era().id(), "control: the NULL army's era is not this army's era");
        assertEquals("null", other.era().faction(), "an army id without a faction file takes the NULL content");
        assertFalse(other.json().has("era"), "nothing is written while the era is the default");
        assertTrue(other.setEra("jamato"));
        assertFalse(other.setEra("jamato"));
        WorldState.root().addProperty(LeaderArmy.ERA_KEY, "spoke");
        assertEquals("jamato", other.era().id());
        assertEquals("spoke", nul.era().id(), "control: and the other way round");
        var saved = other.json();
        assertEquals("jamato", saved.get("era").getAsString());
        assertTrue(other.setEra("spoke"));
        other.read(saved);
        assertEquals("jamato", other.era().id(), "the era survives a write / read of the army record");
        saved.remove("era");
        other.read(saved);
        assertEquals("spoke", other.era().id(), "a record without the key = the default era");
    }

    @Test void eraLookupFallsBackByData() {
        assertEquals("spoke", FactionDefs.era("null", null).id());
        assertEquals("spoke", FactionDefs.era("null", "old-unknown-value").id());
        assertEquals("jamato", FactionDefs.era("gt_no_such_file", "jamato").id());
        assertSame(FactionDefs.era("null", "jamato"), FactionDefs.era("gt_no_such_file", "jamato"));
    }

    @Test void leaderKitNamesItsFactionAndEra() {
        var jamato = FactionDefs.leaderKitOwner("null:JamatoP");
        assertEquals("null", jamato.faction());
        assertEquals("jamato", jamato.id());
        assertEquals("spoke", FactionDefs.leaderKitOwner("null:SpokeIsHere").id());
        assertNull(FactionDefs.leaderKitOwner("null:soldier"));
        assertEquals("jamato", EquipmentFixtures.eraForLeader("null:JamatoP"), "the NULL-only lookup is unchanged");
    }

    @Test void theActiveRosterDrivesBothPanelsAndKeepsEarlierKitsOut() {
        var army = LeaderArmy.nul();
        var before = Roster.of(army, null);
        var wraiths = before.ranks().stream().filter(UnitRank::wraith).toList();
        assertEquals(java.util.List.of("wraith", "wraith_spear", "wraith_cart"), wraiths.stream().map(r -> r.key).toList());
        for (var rank : wraiths) assertNotNull(before.era().defaultBot(rank.key));
        assertEquals("null:soldier", before.era().roster().get("soldier"));
        var sections = StrikePanel.sections(java.util.List.of(army));
        assertEquals(2, java.util.Arrays.stream(StrikePanel.genLayout(sections, null)).filter(c -> c == StrikePanel.Control.RANK).count());
        assertEquals(2, java.util.Arrays.stream(StrikePanel.templateLayout(army, null)).filter(c -> c == StrikePanel.Control.TPL_RANK).count());

        assertTrue(army.setEra("jamato"));
        var after = Roster.of(army, null);
        assertTrue(after.ranks().stream().noneMatch(UnitRank::wraith));
        assertEquals("null:soldier.jamato", after.era().roster().get("soldier"));
        assertNull(after.era().defaultBot("wraith_spear"));
        assertTrue(java.util.Arrays.stream(StrikePanel.genLayout(sections, null)).noneMatch(c -> c == StrikePanel.Control.WRAITHS || c == StrikePanel.Control.RANK));
        assertTrue(java.util.Arrays.stream(StrikePanel.templateLayout(army, null)).noneMatch(c -> c == StrikePanel.Control.TPL_WRAITHS || c == StrikePanel.Control.TPL_RANK));
    }

    @Test void checksTakeTheEraTheyAreAskedAbout() {
        var spoke = FactionDefs.era("null", "spoke");
        var jamato = FactionDefs.era("null", "jamato");
        assertTrue(NullArmy.Rank.inEra(NullArmy.Rank.WRAITH, spoke));
        assertFalse(NullArmy.Rank.inEra(NullArmy.Rank.WRAITH, jamato));
        assertEquals(jamato.missing(NullArmy.Rank.WRAITH.label), NullArmy.Rank.eraNote(NullArmy.Rank.WRAITH, jamato));
        assertTrue(spoke.hasPerson("slicee"));
        assertFalse(jamato.hasPerson("slicee"));
        assertEquals(Positions.ref(Positions.named("slicee"), spoke), Positions.ref(Positions.named("slicee"), jamato));
        assertNull(FactionDefs.Feature.HORN.refusal(spoke));
        assertNull(FactionDefs.Feature.HORN.refusal(jamato));
        // 不带参数的 = NULL 军现在的时期
        WorldState.root().addProperty(LeaderArmy.ERA_KEY, "jamato");
        assertFalse(NullArmy.Rank.inEra(NullArmy.Rank.WRAITH, LeaderArmy.nullEra()));
        assertFalse(LeaderArmy.nullEra().hasPerson("slicee"));
        assertNull(FactionDefs.Feature.HORN.refusal(LeaderArmy.nullEra()));
        WorldState.root().remove(LeaderArmy.ERA_KEY);
        assertTrue(NullArmy.Rank.inEra(NullArmy.Rank.WRAITH, LeaderArmy.nullEra()));
        assertTrue(LeaderArmy.nullEra().hasPerson("slicee"));
        assertNull(FactionDefs.Feature.HORN.refusal(LeaderArmy.nullEra()));
    }
}
