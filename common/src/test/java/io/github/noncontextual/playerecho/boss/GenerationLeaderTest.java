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
                   {"id":"lead","value":{"treatment":{"leader":true,"as":"commander","skills":[]},"bot":"preset:person:LettuceK.law_leader","count":1,"reserve":false}},
                   {"id":"main","value":{"treatment":{"troop":"law/lawman"},"count":2,"reserve":false}},
                   {"id":"backup","value":{"treatment":{"troop":"law/lawman"},"count":3,"reserve":true}}],
                   "entrance":{"mode":"instant"},"after":"attack"}],"settings":{}}
                """.formatted(ID, FactionDefs.customArmy(ID))).getAsJsonObject();
        // schema 4 由 migrate 在读玩家分区时改写成 5
        com.google.gson.JsonObject root = new com.google.gson.JsonObject(), all = new com.google.gson.JsonObject();
        all.add(ID.toString(), input);
        root.add("factionTemplates", all);
        io.github.noncontextual.playerecho.migrate.Migrations.player(root, "test");
        var template = FactionTemplateLoader.parse(input);
        assertEquals(6, template.size());
        var squad = template.squads().getFirst();
        assertTrue(squad.skills().isEmpty());
        assertEquals(FactionTemplate.Mode.INSTANT, squad.entrance().mode());
        assertEquals("LettuceK", BossSummons.spec(template, squad).leaderName());
        var positions = squad.positions();
        assertTrue(positions.getFirst().leads());
        assertEquals(2, positions.size(), "the rc.4 reserve row merges into the main row with the same Bot (ontology §8 step 4)");
        assertEquals("preset:troop:law_lawman.lettuce", positions.get(1).bot());
        assertEquals(5, positions.get(1).count());
        assertEquals(2, positions.get(1).field());
        var modified = squad.update(positions.get(1).choose("preset:troop:law_elite.lettuce"));
        assertEquals("preset:troop:law_elite.lettuce", modified.positions().get(1).bot());
        var edited = template.withSquad(0, modified);
        var json = FactionTemplateLoader.encode(edited);
        assertEquals(FactionTemplateLoader.SCHEMA, json.get("schema").getAsInt());
        assertFalse(json.getAsJsonArray("squads").get(0).getAsJsonObject().has("members"));
        assertEquals(edited, FactionTemplateLoader.parse(json));
        assertEquals(List.of("hornRaid", "hornReinforce"), BossSummons.spec("lettucek").recipes());
    }

    @Test void onlyDraftsMayKeepZeroCountsAndOnlyOneRowLeads() {
        var rows = Position.json(List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("law", "lawman").bot, 0)));
        assertEquals(0, Position.read(rows, false).getFirst().count());
        assertThrows(IllegalArgumentException.class, () -> Position.read(rows, true));
        var value = rows.get(0).getAsJsonObject();
        value.addProperty("count", 1);
        value.addProperty("field", "1");
        assertThrows(IllegalArgumentException.class, () -> Position.read(rows, true));
        value.addProperty("field", 1);
        assertEquals(1, Position.read(rows, true).getFirst().field());
        var leaders = Position.json(List.of(Position.leader("a", "preset:person:LettuceK.law_leader", new com.google.gson.JsonArray(), null),
                Position.leader("b", "preset:person:LettuceK.law_leader", new com.google.gson.JsonArray(), null)));
        assertThrows(IllegalArgumentException.class, () -> Position.read(leaders, true));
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
        var first = SummonOutlook.preview(template, null, ID, 3, 0, template.id());
        assertEquals(3, first.regular());
        assertEquals(0, first.named());
        assertEquals(first, SummonOutlook.preview(template, null, ID, 3, 0, template.id()));
        assertEquals(100, SummonOutlook.preview(template, null, ID, 100, 100, template.id()).total(), "编制 310 人，名额 100 只预览 100");
    }

    @Test void presetCapacityIncludesAuxiliariesAndReservesLaterLeaders() {
        var template = FactionTemplateLoader.builtin("lettucek");
        var preview = SummonOutlook.preview(template, null, ID, 2, NullArmy.MAX_FIGHTERS, template.id());
        assertEquals(2, preview.total());
        assertEquals(0, preview.named());

        var squad = template.squads().getFirst();
        var aux = squad.positions().stream().filter(row -> row.aux() != null).findFirst().orElseThrow();
        var troop = squad.positions().get(1);
        var first = new FactionTemplate.Squad(squad.preset(), List.of(aux), squad.entrance(), java.util.Map.of(), squad.after());
        var second = new FactionTemplate.Squad(squad.preset(), List.of(squad.commander(), troop), squad.entrance(), squad.entrances(), squad.after());
        var two = template.withSquads(List.of(first, second));
        var split = SummonOutlook.preview(two, null, ID, 2, 1, two.id());
        assertEquals(1, split.regular());
        assertEquals(1, split.named());
        assertEquals(preview, SummonOutlook.preview(two, null, ID, 2, 0, two.id()));
    }

    @Test void lettuceReplenishesOnlyMissingPositionsAndKeepsItsOwnReserve() {
        var spec = BossSummons.spec("lettucek");
        var main = spec.allocation(false);
        var reserve = spec.allocation(true);
        assertEquals(157, main.values().stream().mapToInt(Integer::intValue).sum(), "49 + m12 在场 108");
        // LAW 没有补兵门技能也按 §9.4 首批：m1 41/39 → 待命 min(2, 59 − 39) = 2，m12 258/108 → 54；其余是剩余数
        assertEquals(java.util.Map.of("m1", 2, "m12", 54), reserve);
        assertEquals(56, BossFixtures.reserveCap(spec), "2 + 54");
        assertTrue(main.keySet().containsAll(reserve.keySet()), "a reserve part is keyed by the row it was split from");
        var lives = new java.util.HashMap<String, String>();
        var ledger = new SummonLedger("LAW", ID, 1, 310, lives::get);
        var wanted = new java.util.LinkedHashMap<String, Integer>();
        for (var p : spec.squad().positions()) if (!p.leads()) wanted.put(p.id(), p.count());
        wanted.forEach((id, count) -> {
            for (int i = 0; i < count; i++) {
                String name = id + "_" + i;
                lives.put(name, "original" + name);
                ledger.accepted(id, i, name);
            }
        });
        assertTrue(ledger.vacancies(spec.squad().positions(), ID, 700, 12).isEmpty());
        String row = main.keySet().iterator().next();
        lives.remove(row + "_0");
        lives.put(row + "_1", "replacement");
        var gaps = ledger.vacancies(spec.squad().positions(), ID, 700, 12);
        assertEquals(List.of(0, 1), gaps.stream().map(SummonLedger.Slot::index).toList());
        assertTrue(gaps.stream().allMatch(slot -> row.equals(slot.row().id()) && !slot.row().reserveOnly()));
    }

    @Test void aFixedNameCannotOccupyTwoSquads() {
        var rows = FactionTemplateLoader.builtin("lettucek").squads().getFirst().positions();
        var names = new java.util.HashSet<String>();
        assertNull(io.github.noncontextual.playerecho.army.Positions.check(rows, null, names));
        assertNotNull(io.github.noncontextual.playerecho.army.Positions.check(rows, null, names));
    }

    @Test
    void factionDisplayNameHasOneSource() {
        assertEquals("黑手党", FactionDefs.label("mafia"));
        assertEquals(FactionDefs.label("mafia"), Kits.builtinLabel("troop:mafia_iron.ashswagg").faction());
        assertEquals(FactionDefs.label("nether"), Kits.builtinLabel("person:ClownPierce.nether_leader").faction());
        assertEquals("LAW", Kits.builtinLabel("troop:law_lawman.lettuce").faction());
        assertEquals("无", Kits.builtinLabel("person:Wemmbu.kingdoms").faction());
        assertEquals("BAT", Kits.builtinLabel("person:Leow0ok.law_war").faction());
    }

    @Test void allocationUsesActualBotPartitionReserveAndDistinctLivesInRowOrder() {
        var row = Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2).choose("custom:1");
        var later = new Position("later", row.count(1).value());
        var reserve = new Position("standby", later.field(0).value());
        var members = new java.util.LinkedHashMap<String, NullArmy.SummonMember>();
        var seat = io.github.noncontextual.playerecho.army.Positions.placement(ID, row, "custom:1", null, false);
        members.put("wrong", new NullArmy.SummonMember("1", io.github.noncontextual.playerecho.army.Positions.placement(ID, row, "custom:2", null, false), true, 0));
        members.put("unknown", new NullArmy.SummonMember("2", io.github.noncontextual.playerecho.army.Positions.placement(ID, row, null, null, false), true, 0));
        members.put("other", new NullArmy.SummonMember("3", io.github.noncontextual.playerecho.army.Positions.placement(UUID.randomUUID(), row, "custom:1", null, false), true, 0));
        members.put("reserve", new NullArmy.SummonMember("4", io.github.noncontextual.playerecho.army.Positions.placement(ID, reserve, "custom:1", null, false), true, 0));
        members.put("one", new NullArmy.SummonMember("5", seat, true, 0));
        members.put("alias", members.get("one"));
        var rows = List.of(reserve, row, later);
        var preview = SummonLedger.allocate(rows, ID, members, 1, 12);
        assertEquals(List.of(new SummonLedger.Slot(row, 0, "one"), new SummonLedger.Slot(row, 1, null),
                new SummonLedger.Slot(reserve, 0, "reserve")), preview);
        assertEquals(preview, SummonLedger.allocate(rows, ID, members, 1, 12));
        assertEquals(6, members.size());
        assertEquals(new SummonLedger.Slot(later, 0, null), SummonLedger.allocate(rows, ID, members, 2, 12).get(2));
    }
}
