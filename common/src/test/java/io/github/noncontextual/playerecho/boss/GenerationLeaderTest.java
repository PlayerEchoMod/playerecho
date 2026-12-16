package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.Position;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** generation_1206 G2.1–G2.3 与阵营显示名一处 */
class GenerationLeaderTest {
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-0000000000b1");

    @Test void onlyTheTreatmentGrantsLeaderSkills() {
        var input = JsonParser.parseString("""
                {"schema":4,"id":"%s","name":"Mixed","army":"%s","aliases":[],
                 "squads":[{"positions":[
                   {"id":"lead","value":{"treatment":{"leader":true,"as":"commander","skills":[]},"bot":"preset:person:LettuceK","count":1,"reserve":false}},
                   {"id":"main","value":{"treatment":{"troop":"law:lawman"},"count":2,"reserve":false}},
                   {"id":"backup","value":{"treatment":{"troop":"law:lawman"},"count":3,"reserve":true}}],
                   "entrance":{"mode":"instant"},"after":"attack"}],"settings":{}}
                """.formatted(ID, FactionDefs.customArmy(ID))).getAsJsonObject();
        var template = FactionTemplateLoader.parse(input);
        assertEquals(6, template.size());
        var squad = template.squads().getFirst();
        assertTrue(squad.skills().isEmpty());
        assertEquals(FactionTemplate.Mode.INSTANT, squad.entrance().mode());
        assertEquals("LettuceK", BossSummons.spec(template, squad).leaderName());
        var positions = squad.positions();
        assertTrue(positions.getFirst().leads());
        assertFalse(positions.get(1).value().reserve());
        assertTrue(positions.get(2).value().reserve());
        var modified = squad.update(positions.get(2).choose("preset:law:elite"));
        assertNull(modified.positions().get(1).value().bot());
        var edited = template.withSquad(0, modified);
        var json = FactionTemplateLoader.encode(edited);
        assertEquals(4, json.get("schema").getAsInt());
        assertFalse(json.getAsJsonArray("squads").get(0).getAsJsonObject().has("members"));
        assertEquals(edited, FactionTemplateLoader.parse(json));
        assertEquals(List.of("hornRaid", "hornReinforce"), BossSummons.spec("lettucek").recipes());
    }

    @Test void onlyDraftsMayKeepZeroCountsAndOnlyLeadersMayDeclareSkills() {
        var rows = Position.json(List.of(Position.troop("lawman", 0)));
        assertEquals(0, Position.read(rows, false).getFirst().count());
        assertThrows(IllegalArgumentException.class, () -> Position.read(rows, true));
        var value = rows.get(0).getAsJsonObject().getAsJsonObject("value");
        value.addProperty("count", 1);
        value.addProperty("reserve", "false");
        assertThrows(IllegalArgumentException.class, () -> Position.read(rows, true));
        value.addProperty("reserve", true);
        value.getAsJsonObject("treatment").add("skills", new com.google.gson.JsonArray());
        assertThrows(IllegalArgumentException.class, () -> Position.read(rows, true));
    }

    @Test void aLeaderOnlyOwnsItsCurrentIncarnation() {
        var lives = new java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        var ledger = new SummonLedger("LAW", ID, 1, 41, lives::get);
        lives.put("LettuceK", "first");
        ledger.accepted("lead", 0, "LettuceK");
        assertTrue(ledger.owns("lettucek"));
        lives.clear();
        assertFalse(ledger.owns("LettuceK"));
        lives.put("LettuceK", "second");
        assertFalse(ledger.owns("LettuceK"));
    }

    @Test void previewRespectsTheRemainingDraftCapacityWithoutClaimingIt() {
        var template = FactionTemplateLoader.builtin("lettucek");
        var first = BossSummons.preview(template, null, ID, 3, 0, template.id());
        assertEquals(3, first.regular());
        assertEquals(0, first.named());
        assertEquals(first, BossSummons.preview(template, null, ID, 3, 0, template.id()));
        assertEquals(41, BossSummons.preview(template, null, ID, 100, 100, template.id()).total());
    }

    @Test void presetCapacityIncludesAuxiliariesAndReservesLaterLeaders() {
        var template = FactionTemplateLoader.builtin("lettucek");
        var preview = BossSummons.preview(template, null, ID, 2, NullArmy.MAX_FIGHTERS, template.id());
        assertEquals(2, preview.total());
        assertEquals(0, preview.named());

        var squad = template.squads().getFirst();
        var aux = squad.positions().stream().filter(row -> row.aux() != null).findFirst().orElseThrow();
        var troop = squad.positions().get(1);
        var first = new FactionTemplate.Squad(squad.era(), List.of(aux), squad.entrance(), java.util.Map.of(), squad.after());
        var second = new FactionTemplate.Squad(squad.era(), List.of(squad.commander(), troop), squad.entrance(), squad.entrances(), squad.after());
        var two = template.withSquads(List.of(first, second));
        var split = BossSummons.preview(two, null, ID, 2, 1, two.id());
        assertEquals(1, split.regular());
        assertEquals(1, split.named());
        assertEquals(preview, BossSummons.preview(two, null, ID, 2, 0, two.id()));
    }

    @Test void lettuceReplenishesOnlyMissingPositionsAndKeepsItsOwnReserve() {
        var spec = BossSummons.spec("lettucek");
        var main = spec.allocation(false);
        var reserve = spec.allocation(true);
        assertEquals(24, main.values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(16, BossFixtures.reserveCap(spec));
        assertTrue(java.util.Collections.disjoint(main.keySet(), reserve.keySet()));
        var lives = new java.util.HashMap<String, String>();
        var ledger = new SummonLedger("LAW", ID, 1, 41, lives::get);
        var wanted = new java.util.LinkedHashMap<>(main);
        wanted.putAll(reserve);
        wanted.forEach((id, count) -> {
            for (int i = 0; i < count; i++) {
                String name = id + "_" + i;
                lives.put(name, "original" + name);
                ledger.accepted(id, i, name);
            }
        });
        assertTrue(ledger.vacancies(spec.squad().positions(), spec.period(), ID, 700, 12).isEmpty());
        String row = main.keySet().iterator().next();
        lives.remove(row + "_0");
        lives.put(row + "_1", "replacement");
        var gaps = ledger.vacancies(spec.squad().positions(), spec.period(), ID, 700, 12);
        assertEquals(List.of(0, 1), gaps.stream().map(SummonLedger.Slot::index).toList());
        assertTrue(gaps.stream().allMatch(slot -> row.equals(slot.row().id()) && !slot.row().value().reserve()));
    }

    @Test void aFixedNameCannotOccupyTwoSquads() {
        var rows = FactionTemplateLoader.builtin("lettucek").squads().getFirst().positions();
        var names = new java.util.HashSet<String>();
        var era = FactionDefs.era("law", "lettuce");
        assertNull(io.github.noncontextual.playerecho.army.Positions.check(rows, era, null, names));
        assertNotNull(io.github.noncontextual.playerecho.army.Positions.check(rows, era, null, names));
    }

    @Test
    void factionDisplayNameHasOneSource() {
        assertEquals("黑手党", FactionDefs.label("mafia"));
        assertEquals(FactionDefs.label("mafia"), Kits.builtinLabel("mafia:iron").faction());
        assertEquals(FactionDefs.label("nether"), Kits.builtinLabel("nether:ClownPierce").faction());
        assertEquals("LAW", Kits.builtinLabel("law:lawman").faction());
        assertEquals("无", Kits.builtinLabel("person:Wemmbu").faction());
        assertEquals("BAT", Kits.builtinLabel("person:Leow0ok").faction());
    }

    @Test void allocationUsesActualBotPartitionReserveAndDistinctLivesInRowOrder() {
        var row = Position.troop("soldier", 2).choose("custom:1");
        var later = new Position("later", row.count(1).value());
        var reserve = new Position("standby", later.reserve(true).value());
        var members = new java.util.LinkedHashMap<String, NullArmy.SummonMember>();
        var seat = Placement.of(row, "custom:1", ID, null, false);
        members.put("wrong", new NullArmy.SummonMember("1", Placement.of(row, "custom:2", ID, null, false), true, 0));
        members.put("unknown", new NullArmy.SummonMember("2", Placement.of(row, null, ID, null, false), true, 0));
        members.put("other", new NullArmy.SummonMember("3", Placement.of(row, "custom:1", UUID.randomUUID(), null, false), true, 0));
        members.put("reserve", new NullArmy.SummonMember("4", Placement.of(reserve, "custom:1", ID, null, false), true, 0));
        members.put("one", new NullArmy.SummonMember("5", seat, true, 0));
        members.put("alias", members.get("one"));
        var rows = List.of(reserve, row, later);
        var preview = SummonLedger.allocate(rows, null, ID, members, 1, 12);
        assertEquals(List.of(new SummonLedger.Slot(row, 0, "one"), new SummonLedger.Slot(row, 1, null),
                new SummonLedger.Slot(reserve, 0, "reserve")), preview);
        assertEquals(preview, SummonLedger.allocate(rows, null, ID, members, 1, 12));
        assertEquals(6, members.size());
        assertEquals(new SummonLedger.Slot(later, 0, null), SummonLedger.allocate(rows, null, ID, members, 2, 12).get(2));
    }
}
