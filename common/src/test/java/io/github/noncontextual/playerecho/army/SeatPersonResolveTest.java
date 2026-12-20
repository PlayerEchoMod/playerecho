package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.WorldState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** design/player_layer_1213.md §3 P5a：座位出兵与人物出兵改走 Players.resolve，逐阵营 roster 行 × 时期、逐人物 × 时期与旧路径相同 */
class SeatPersonResolveTest {
    private static final Predicate<String> FREE = n -> false;

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void restore() {
        WorldState.root().remove(LeaderArmy.PRESET_KEY);
        LeaderArmy.clearAll();
        GlobalRng.reset();
    }

    @Test void troopRowsNameTheirBotAndOverlaysReplaceIt() {
        var row = io.github.noncontextual.playerecho.unit.Position.bot(TroopFixture.SOLDIER.bot, 1);
        String ref = row.bot();
        assertEquals(ref, row.choose(ref).bot());
        var explicit = Positions.overlay(row, ref, 2, false, "preset:troop:null_general.spoke");
        assertEquals(2, explicit.count());
        assertEquals(ref, explicit.bot(), "an explicit pick wins over the legacy replacement");
        assertEquals("preset:troop:null_general.spoke", Positions.overlay(row, null, null, false, "preset:troop:null_general.spoke").bot());
        assertEquals(0, Positions.overlay(row, null, null, true, null).count());
        for (String f : ContentRegistry.get().factionIds()) for (String leader : io.github.noncontextual.playerecho.kits.FactionDefs.leaderIds(f))
            for (String bot : io.github.noncontextual.playerecho.kits.FactionDefs.leader(f, leader).troops())
                assertNotNull(Players.bot(null, bot), f + "/" + leader + "/" + bot);
    }

    @Test void commanderLettersUsedUpRefuse() {
        assertNull(RosterFixtures.resolve(Players.player(null, "preset:troop:null_commander.spoke"), Players.Entries.NONE, n -> true, FREE));
    }

    @Test void explicitBotKeepsStyleWhenGearChangesAndSkillsWhenStyleChanges() {
        var a = EntryFixtures.preset("preset:person:underscore.null", "TestBot", "troop:null_soldier.spoke", null, 2);
        var b = EntryFixtures.preset("preset:person:underscore.null", "TestBot", "troop:null_wraith.spoke", null, 2);
        var c = EntryFixtures.preset("preset:person:underscore.null", "TestBot", "troop:null_wraith.spoke", "preset:troop:null_soldier.spoke", 2);
        assertEquals(a.habits(), b.habits());
        assertEquals(a.prefs(), b.prefs());
        assertEquals(a.profile(), b.profile());
        assertNotEquals(b.profile(), c.profile());
        assertTrue(a.actions().contains("underscoreCannon"));
        assertFalse(c.actions().contains("underscoreCannon"));
        b.habits().forEach((key, v) -> { if (key.startsWith("tier.")) assertEquals(v, c.habits().get(key), key); });
    }
    @Test void overridesAreScopedToSquadAndRowAndDoNotMutateTheTemplate() {
        var source = com.google.gson.JsonParser.parseString("""
                {"factionOverrides":{"factions":{"null":{"remove":["preset:troop:null_general.spoke"]}},
                 "templates":{"test":{"squads":[{"positions":[
                    {"id":"main","value":{"bot":"preset:troop:null_soldier.jamato","count":2}},
                    {"id":"stock","value":{"bot":"preset:troop:null_commander.spoke","count":1}}]}]}}}}
                """).getAsJsonObject();
        var rows = java.util.List.of(new Position("main", Position.bot(TroopFixture.SOLDIER.bot, 4).value()),
                new Position("stock", Position.bot(TroopFixture.SOLDIER.bot, 3).field(0).value()),
                new Position("gone", Position.bot(TroopFixture.GENERAL.bot, 1).value()));
        var result = Positions.effective(source, "test", 0, rows);
        assertEquals(java.util.List.of(rows.get(0).choose("preset:troop:null_soldier.jamato").count(2), rows.get(1).choose("preset:troop:null_commander.spoke").count(1)), result);
        assertEquals(java.util.List.of(rows.get(0), rows.get(1)), Positions.effective(source, "test", 1, rows), "only the per-Bot remove applies to another squad");
        assertEquals(4, rows.getFirst().count());
        assertEquals(TroopFixture.SOLDIER.bot, rows.get(1).bot());
    }
}
