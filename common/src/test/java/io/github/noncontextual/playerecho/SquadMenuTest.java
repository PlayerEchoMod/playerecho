package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.TroopFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** AC-SQUAD-UI-2：列表排序、模板入队规则与快捷选择集合。 */
class SquadMenuTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000123");
    private static final TroopFixture S = TroopFixture.SOLDIER, G = TroopFixture.GENERAL;

    @AfterEach
    void clean() { LeaderArmy.clearAll(); OrderFixtures.reset(); }

    @Test void independentEditsCoverAllFourCombinationsAndRoundtrip() {
        var army = LeaderArmy.nul();
        army.members.put("a", 3); army.members.put("other", 4);
        army.squadTerrain.put(3, false);
        for (boolean dig : new boolean[]{false, true}) for (boolean place : new boolean[]{false, true}) {
            army.squadDig.put(3, dig); army.squadPlace.put(3, place);
            assertEquals(dig, LeaderArmy.digAllowed("A"));
            assertEquals(place, LeaderArmy.placeAllowed("a"));
            assertEquals(dig || place, OrderFixtures.terrainAllowed("a"));
            assertTrue(LeaderArmy.digAllowed("other")); assertTrue(LeaderArmy.placeAllowed("other"));
            var saved = army.file.json();
            army.squadDig.clear(); army.squadPlace.clear(); army.file.read(saved);
            assertEquals(dig, army.digAllowed(3)); assertEquals(place, army.placeAllowed(3));
        }
        army.squadDig.remove(3);
        assertFalse(army.digAllowed(3), "clearing one override falls back to the legacy squad setting");
        assertTrue(army.placeAllowed(3), "clearing dig preserves the independent place override");
        var bad = army.file.json();
        bad.add(LeaderArmy.SQUAD_DIG, com.google.gson.JsonParser.parseString("{\"3\":true,\"4\":\"on\",\"" + Squad.COUNT + "\":true}"));
        army.file.read(bad);
        assertEquals(java.util.Map.of(3, true), army.squadDig);
        assertEquals(java.util.Map.of(3, true), army.squadPlace);
    }

    @Test void eachOperationMustBeAllowedByEveryOwningArmy() {
        var first = LeaderArmy.nul(); var second = LeaderArmy.of("other");
        first.members.put("shared", 1); second.members.put("shared", 2);
        first.squadDig.put(1, true); first.squadPlace.put(1, false);
        second.squadDig.put(2, false); second.squadPlace.put(2, true);
        assertFalse(LeaderArmy.digAllowed("shared")); assertFalse(LeaderArmy.placeAllowed("shared"));
        assertFalse(OrderFixtures.terrainAllowed("shared"), "permissions from different armies cannot be combined");
        assertTrue(LeaderArmy.digAllowed("map-bot")); assertTrue(LeaderArmy.placeAllowed("map-bot"));
    }

    @Test
    void poolsThenTemplatesThenManualAndNoEmptyNumbers() {
        LeaderArmy a = LeaderArmy.nul();
        a.squads[9].template = new Squad.Binding(OWNER, new SquadTemplates.Template("T9", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
        a.squads[2].template = new Squad.Binding(OWNER, new SquadTemplates.Template("T2", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
        SquadTemplates.Roster r = new SquadTemplates.Roster();
        r.add(7, S.bot, java.util.UUID.randomUUID().toString(), seat(S)); r.add(1, G.bot, java.util.UUID.randomUUID().toString(), seat(G));
        int auxiliary = Squad.auxiliaryPool("Wemmbu");
        a.members.put("wemmbu", auxiliary);
        assertEquals(List.of(28, 29, 30, 31, 32, 33, 36, 37, 159, auxiliary, 2, 9, 1, 7), SquadPanel.list(a, r));
    }

    @Test
    void ordinaryAcceptsAllAndPoolsAcceptOnlyTheirKind() {
        LeaderArmy a = LeaderArmy.nul();
        SquadTemplates.Roster r = new SquadTemplates.Roster();
        assertNull(SquadPanel.moveReason(a.squads[4], r, seat(S)));
        assertNull(SquadPanel.moveReason(a.squads[4], r, slicee()));
        assertNull(SquadPanel.moveReason(a.squads[28], r, seat(S)));
        assertEquals("不是它的未编队位置", SquadPanel.moveReason(a.squads[29], r, seat(S)));
        Squad slicee = a.squads[Squad.personPool("slicee")];
        assertNull(SquadPanel.moveReason(slicee, r, slicee()));
        assertEquals("不是它的未编队位置", SquadPanel.moveReason(slicee, r, seat(S)));
        assertEquals("不是它的未编队位置", SquadPanel.moveReason(slicee, r, io.github.noncontextual.playerecho.army.SquadPersons.byId("underscore").spec().placement()));
    }

    @Test
    void templateMatchesKindsAndChecksCapacityIncludingPending() {
        LeaderArmy a = LeaderArmy.nul();
        Squad sq = a.squads[3];
        sq.template = new Squad.Binding(OWNER, new SquadTemplates.Template("T", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1), Positions.named("slicee"))));
        SquadTemplates.Roster r = new SquadTemplates.Roster();
        assertNull(SquadPanel.moveReason(sq, r, seat(S)));
        assertEquals("兵种不符", SquadPanel.moveReason(sq, r, seat(G)));
        r.add(3, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        assertEquals("已满", SquadPanel.moveReason(sq, r, seat(S)));
        assertNull(SquadPanel.moveReason(sq, r, slicee()));
        assertEquals("人物位不符", SquadPanel.moveReason(sq, r, io.github.noncontextual.playerecho.unit.Placement.single("other")));
        r.add(3, null, "slicee", slicee()); r.pendingPerson.add("slicee");
        assertEquals("已满", SquadPanel.moveReason(sq, r, slicee()));
    }

    @Test
    void shortcutsReplaceSelectionAndDoNotLeakOwnedAll() {
        SquadPanel.Ui u = new SquadPanel.Ui();
        assertTrue(u.squads.isEmpty()); assertFalse(u.owned);
        int auxiliary = Squad.auxiliaryPool("Wemmbu");
        List<Integer> displayed = List.of(28, 29, 30, 31, 32, 33, 36, 37, auxiliary, 2, 5);
        SquadPanel.select(u, SquadPanel.Selection.ALL, displayed);
        assertEquals(Set.copyOf(displayed), u.squads);
        assertArrayEquals(new String[]{null, "all"}, SquadPanel.selector(u));
        SquadPanel.select(u, SquadPanel.Selection.POOLS, displayed);
        assertEquals(Set.of(28,29,30,31,32,33,36,37,auxiliary), u.squads); assertFalse(u.owned);
        assertArrayEquals(new String[]{"null", "0s,0g,0c,0w,0wraith_spear,0wraith_cart,0slicee,0underscore,0aux:wemmbu"}, SquadPanel.selector(u));
        SquadPanel.select(u, SquadPanel.Selection.NONE, List.of());
        assertTrue(u.squads.isEmpty()); assertFalse(u.owned);
        u.squads.add(5); u.squads.add(2);
        assertArrayEquals(new String[]{"null", "2,5"}, SquadPanel.selector(u));
    }
    @Test void terrainPermissionBelongsToArmyAndSurvivesReload() {
        LeaderArmy first = LeaderArmy.of("null"), second = LeaderArmy.of("other");
        first.members.put("owned", 1); second.members.put("other", 2);
        first.terrain = false;
        assertFalse(OrderFixtures.terrainAllowed("owned"));
        assertTrue(OrderFixtures.terrainAllowed("other"));
        assertTrue(OrderFixtures.terrainAllowed("map_bot"));
        var saved = first.file.json();
        first.terrain = true;
        first.file.read(saved);
        assertFalse(first.terrain);
        assertFalse(OrderFixtures.terrainAllowed("owned"));
        saved.remove("terrain");
        first.file.read(saved);
        assertTrue(first.terrain, "old saves keep terrain editing enabled");
    }

    /** 11-08：地形破坏按编队，单独设置 > 没单独设的默认；查询只看这名兵所在的编队 */
    @Test void terrainLookupIsSquadSettingThenDefault() {
        LeaderArmy army = LeaderArmy.of("null");
        army.members.put("a", 3); army.members.put("b", 4); army.members.put("pooled", Squad.POOL_SOLDIER);
        army.terrain = true;
        army.squadTerrain.put(3, false);
        assertFalse(OrderFixtures.terrainAllowed("a"), "own setting off wins over the default");
        assertTrue(OrderFixtures.terrainAllowed("b"), "no own setting follows the default");
        assertTrue(OrderFixtures.terrainAllowed("pooled"));
        army.terrain = false;
        army.squadTerrain.put(4, true);
        assertTrue(OrderFixtures.terrainAllowed("b"), "own setting on wins over a default of off");
        assertFalse(OrderFixtures.terrainAllowed("pooled"), "unassigned pools follow the default too");
        assertTrue(OrderFixtures.terrainAllowed("map_bot"), "a bot outside every army is unaffected");
        var saved = army.file.json();
        assertEquals(java.util.Set.of("3", "4"), saved.getAsJsonObject(LeaderArmy.SQUAD_TERRAIN).keySet(), "only squads with their own setting are written");
        army.squadTerrain.clear(); army.terrain = true;
        army.file.read(saved);
        assertEquals(java.util.Map.of(3, false, 4, true), army.squadTerrain);
        assertFalse(army.terrain);
        army.squadTerrain.clear();
        assertFalse(army.file.json().has(LeaderArmy.SQUAD_TERRAIN), "no own settings = no key");
        army.members.clear(); army.squadTerrain.clear(); army.terrain = true;
    }

    /** 11-08 迁移：旧档只有全军开关 terrain = 没单独设的编队的默认，什么都不丢；坏项丢掉不连累别的项 */
    @Test void oldArmyTerrainFlagBecomesTheDefault() {
        LeaderArmy army = LeaderArmy.of("null");
        var old = army.file.json();
        old.remove(LeaderArmy.SQUAD_TERRAIN);
        old.addProperty("terrain", false);
        army.file.read(old);
        assertFalse(army.terrain, "the old army flag is the default");
        assertTrue(army.squadTerrain.isEmpty(), "no squad has its own setting after migration");
        army.members.put("old", 7);
        assertFalse(OrderFixtures.terrainAllowed("old"), "a soldier of an old save keeps the old army behaviour");
        assertEquals(java.util.Map.of(2, true, 0, false), LeaderArmy.readTerrainTable(com.google.gson.JsonParser.parseString(
                "{\"2\":true,\"0\":false,\"" + Squad.COUNT + "\":true,\"-1\":false,\"x\":true,\"5\":\"on\",\"6\":{}}"), LeaderArmy.SQUAD_TERRAIN));
        assertTrue(LeaderArmy.readTerrainTable(null, LeaderArmy.SQUAD_TERRAIN).isEmpty());
        army.members.clear(); army.terrain = true;
    }

    @Test void activeTargetIdsSurviveReloadAndMissingMods() {
        var army = LeaderArmy.nul();
        army.activeTargets.add("minecraft:cow");
        army.activeTargets.add("missing_mod:neutral");
        var saved = army.file.json();
        army.file.read(saved);
        assertEquals(Set.of("minecraft:cow", "missing_mod:neutral"), army.activeTargets);
        saved.remove("activeTargets");
        army.file.read(saved);
        assertTrue(army.activeTargets.isEmpty());
        saved.addProperty("activeTargets", "invalid");
        army.file.read(saved);
        assertTrue(army.activeTargets.isEmpty());
    }

    /** AC-PEARL-CREW-5（11-08 起没有「— 队员 —」类别牌，R14）：pearl 选编队的队员排在最后、另起一行；没有队员时逐格分页 */
    @Test void pearlPickPutsCrewOnTheirOwnRowsLast() {
        final int C = SquadPanel.CREW_CELL, E = SquadPanel.CELL_EMPTY;
        var plain = SquadPanel.pickLayout(50, 0);
        assertEquals(2, plain.size());
        for (int i = 0; i < SquadPanel.HEADS; i++) assertEquals(i, plain.get(0)[i]);
        assertEquals(49, plain.get(1)[4]);
        assertEquals(E, plain.get(1)[5]);

        var mixed = SquadPanel.pickLayout(5, 2);
        assertEquals(1, mixed.size());
        assertEquals(4, mixed.get(0)[4]);
        for (int i = 5; i < 9; i++) assertEquals(E, mixed.get(0)[i], "rest of the squad row stays empty");
        assertEquals(C, mixed.get(0)[9]);
        assertEquals(C + 1, mixed.get(0)[10]);

        assertEquals(C, SquadPanel.pickLayout(9, 1).get(0)[9], "a full squad row needs no padding");
        assertArrayEquals(new int[]{C, C + 1}, java.util.Arrays.copyOf(SquadPanel.pickLayout(0, 2).get(0), 2));

        var spill = SquadPanel.pickLayout(44, 3);
        assertEquals(2, spill.size(), "the crew row starts on the next page");
        assertArrayEquals(new int[]{C, C + 1, C + 2}, java.util.Arrays.copyOf(spill.get(1), 3));

        var long_ = SquadPanel.pickLayout(5, 45);
        assertEquals(2, long_.size());
        assertEquals(C + 35, long_.get(0)[44]);
        assertEquals(C + 36, long_.get(1)[0], "crew continue at the top of the next page");
        assertEquals(C + 44, long_.get(1)[8]);
        assertEquals("出 32 人：第 1、3 队 30 名 + 队员 2 名", PanelFixtures.text(SquadPanel.pearlLine("第 1、3 队", 30, 2)), "owner 11-08 example");
        assertEquals("出 2 人：队员 2 名", PanelFixtures.text(SquadPanel.pearlLine(null, 0, 2)));
    }

    private static io.github.noncontextual.playerecho.unit.Placement seat(io.github.noncontextual.playerecho.army.TroopFixture rank) {
        var row = io.github.noncontextual.playerecho.unit.Position.bot(rank.bot, 1);
        var ref = io.github.noncontextual.playerecho.army.TroopFixture.bot(io.github.noncontextual.playerecho.army.TroopFixture.era(rank.faction, null), rank.key);
        return io.github.noncontextual.playerecho.army.Positions.placement(null, row, ref, null, false);
    }

    private static io.github.noncontextual.playerecho.unit.Placement slicee() {
        return io.github.noncontextual.playerecho.army.SquadPersons.byId("slicee").spec().placement();
    }
}
