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
        WorldState.root().remove(LeaderArmy.ERA_KEY);
        LeaderArmy.clearAll();
        GlobalRng.reset();
    }

    @Test void onlyUnspecifiedTroopsFollowTheEra() {
        var row = io.github.noncontextual.playerecho.unit.Position.troop("soldier", 1);
        var spoke = FactionDefs.era("null", "spoke");
        var jamato = FactionDefs.era("null", "jamato");
        String ref = Positions.ref(row, spoke);
        assertNotEquals(ref, Positions.ref(row, jamato));
        assertEquals(ref, Positions.ref(row.choose(ref), jamato));
        var explicit = Positions.overlay(row, ref, 2, java.util.Map.of("soldier", "preset:null:general"));
        assertEquals(2, explicit.count());
        assertEquals(ref, Positions.ref(explicit, jamato));
        assertEquals(0, Positions.overlay(row, null, null, java.util.Collections.singletonMap("soldier", null)).count());
        for (String f : ContentRegistry.get().factionIds()) for (String era : EquipmentFixtures.eraIds(f)) {
            var period = FactionDefs.era(f, era);
            for (String key : period.roster().keySet()) assertNotNull(Players.bot(null, period.defaultBot(key)), f + "/" + era + "/" + key);
        }
    }

    @Test void commanderLettersUsedUpRefuse() {
        assertNull(RosterFixtures.resolve(Players.player(null, "preset:null:commander"), Players.Entries.NONE, n -> true, FREE));
    }

    @Test void explicitBotKeepsStyleWhenGearChangesAndSkillsWhenStyleChanges() {
        var a = EntryFixtures.preset("preset:person:_________", "TestBot", "null:soldier", null, 2);
        var b = EntryFixtures.preset("preset:person:_________", "TestBot", "null:wraith", null, 2);
        var c = EntryFixtures.preset("preset:person:_________", "TestBot", "null:wraith", "preset:null:soldier", 2);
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
                {"factionOverrides":{"factions":{"null":{"remove":["soldier"]}},
                 "templates":{"test":{"squads":[{"positions":[
                    {"id":"main","value":{"bot":"preset:null:soldier","count":2}},
                    {"id":"stock","value":{"bot":"preset:null:commander","count":1}}]}]}}}}
                """).getAsJsonObject();
        var role = Position.Treatment.troop("soldier");
        var rows = java.util.List.of(new Position("main", new Position.Value(role, null, 4, false)),
                new Position("stock", new Position.Value(role, null, 3, true)));
        var era = FactionDefs.era("null", "spoke");
        var result = Positions.effective(source, "test", 0, era, rows);
        assertEquals(rows.getFirst().choose("preset:null:soldier").count(2), result.getFirst());
        assertEquals(rows.getLast().choose("preset:null:commander").count(1), result.getLast());
        assertTrue(Positions.effective(source, "test", 1, era, rows).isEmpty());
        assertEquals(4, rows.getFirst().count());
        assertNull(rows.getLast().value().bot());
    }
}
