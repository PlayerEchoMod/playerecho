package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.RosterFixtures;
import io.github.noncontextual.playerecho.army.EntryFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.deploy.StealthSites;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.brain.assign.Repertoire;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** design/army_model.md S5：兵种是阵营文件 roster 里的行；池、模板、生成数量、号角参数、打法表都按阵营 */
class RankRosterTest {
    private static final String LAW = "law";

    @Test void theNullRanksKeepTheirOrdinalsNamesAndFields() {
        UnitRank[] nul = NullArmy.Rank.values();
        var spear = NullArmy.Rank.byKey(LeaderArmy.ROOT_KEYED, "wraith_spear");
        var cart = NullArmy.Rank.byKey(LeaderArmy.ROOT_KEYED, "wraith_cart");
        assertArrayEquals(new UnitRank[]{NullArmy.Rank.SOLDIER, NullArmy.Rank.GENERAL, NullArmy.Rank.COMMANDER,
                NullArmy.Rank.WRAITH, spear, cart}, nul);
        for (int i = 0; i < 4; i++) assertEquals(i, nul[i].ordinal());
        // 存档里的写法（补给任务记录的 rank）与原来的枚举名相同
        assertEquals(List.of("SOLDIER", "GENERAL", "COMMANDER", "WRAITH", "WRAITH_SPEAR", "WRAITH_CART"), java.util.Arrays.stream(nul).map(UnitRank::name).toList());
        assertSame(NullArmy.Rank.WRAITH, NullArmy.Rank.valueOf("WRAITH"));
        assertSame(NullArmy.Rank.GENERAL, NullArmy.Rank.byKey(LeaderArmy.ROOT_KEYED, "general"));
        assertNull(NullArmy.Rank.byKey(LeaderArmy.ROOT_KEYED, "lawman"));
        assertEquals(List.of("alnum", "underscored", "letters", "pool", "pool", "pool"), java.util.Arrays.stream(nul).map(r -> r.naming).toList());
        assertTrue(NullArmy.Rank.COMMANDER.vanguard && io.github.noncontextual.playerecho.army.Positions.letters(null, io.github.noncontextual.playerecho.unit.Position.troop("commander", 1), LeaderArmy.nullEra()) && NullArmy.Rank.WRAITH.survivesToken);
        assertFalse(NullArmy.Rank.SOLDIER.vanguard || io.github.noncontextual.playerecho.army.Positions.letters(null, io.github.noncontextual.playerecho.unit.Position.troop("general", 1), LeaderArmy.nullEra()));
        assertArrayEquals(new UnitRank[]{NullArmy.Rank.COMMANDER, cart, spear, NullArmy.Rank.WRAITH,
                NullArmy.Rank.GENERAL, NullArmy.Rank.SOLDIER}, NullArmy.Rank.spawnOrder("null"));
        assertArrayEquals(SquadTemplates.SPAWN_ORDER, NullArmy.Rank.spawnOrder("null"));
        // 没有阵营文件的军队 id 用 NULL 的那几行（同一批实例）
        assertSame(NullArmy.Rank.roster("null"), NullArmy.Rank.roster("no_such_faction"));
    }

    @Test void theLawRosterIsItsOwnFourRows() {
        UnitRank[] law = NullArmy.Rank.roster(LAW);
        assertEquals(List.of("grunt", "lawman", "elite", "elytramacer"), java.util.Arrays.stream(law).map(r -> r.key).toList());
        for (int i = 0; i < 4; i++) {
            assertEquals(i, law[i].ordinal());
            assertEquals(LAW, law[i].faction);
            assertEquals(28 + i, Squad.pool(law[i]));
        }
        assertSame(NullArmy.Rank.COMMANDER, NullArmy.Rank.byKey("null", "commander"));
        assertFalse(io.github.noncontextual.playerecho.army.Positions.letters(null, io.github.noncontextual.playerecho.unit.Position.troop(law[2].key, 1), FactionDefs.era(LAW, null)) || law[2].vanguard);
        assertArrayEquals(new UnitRank[]{law[3], law[2], law[1], law[0]}, NullArmy.Rank.spawnOrder(LAW));
        // 池表由 roster 生成：首字母不唯一的兵种用整个键
        assertArrayEquals(new int[]{28, 29, 30, 31, 38}, java.util.Arrays.copyOf(Squad.poolNos(LAW), 5));
        // 别的阵营的写法不和 NULL 池表里的写法相同：commander 写 0commander，不写 0c
        assertEquals(List.of("0grunt", "0l", "0elite", "0elytramacer", "0Deputy_Ace", "0SargeLAW", "0SargeRaxby", "0the_Oroboros", "0TheG0DofWar", "0Purpled"),
                Squad.pools(LAW).stream().limit(10).map(p -> p.aliases().getFirst()).toList());
        assertEquals(List.of(List.of("0s", "0士兵"), List.of("0g", "0将军"), List.of("0c", "0指挥官"), List.of("0w", "0Wraith", "0wraith"),
                        List.of("0wraith_spear"), List.of("0wraith_cart"), List.of("0slicee"), List.of("0underscore")),
                Squad.POOL_LIST.stream().limit(8).map(Squad.Pool::aliases).toList());
        assertEquals("未编队：Elytramacer", Squad.poolName(LAW, 31));
        assertEquals(-1, Squad.poolOf(LAW, "0commander"));   // 11-29 并进精锐（kit_eras.md §4.2），没有自己的池
        // 不带阵营写出来的写法（NULL 池表、编号本身）读回来还是同一个编号（0c = 30 号池，在 LAW 是 Elite 的池）
        assertEquals(28, Squad.poolOf(LAW, "0s"));
        assertEquals(30, Squad.poolOf(LAW, "0c"));
        assertTrue(Squad.exists(LAW, 31) && !Squad.exists(LAW, 32) && Squad.exists("null", 32) && Squad.exists("null", 31) && !Squad.exists("null", 0) && Squad.exists("null", 27));
        assertEquals(31, Squad.poolOf(LAW, "31"));
        assertEquals(32, Squad.poolOf("null", "0wraith_spear"));
        assertEquals(-1, Squad.poolOf("null", "0l"));
        assertEquals(38, Squad.poolOf(LAW, "0deputy_ace"));
        assertEquals(-1, Squad.poolOf("null", "0Deputy_Ace"));
        assertEquals(-1, Squad.poolOf(LAW, "0slicee"));
        assertArrayEquals(new int[]{38, 39, 40, 41, 42, 72, 73, 74}, LeaderDispatcher.parseSquad(LAW, "0p"));
        // 勾选的写法：不带阵营写出、带阵营读回，池号不变
        SquadScope mask = SquadScope.of(List.of(3, 31));
        assertEquals(mask, LeaderDispatcher.parseSquads(LAW, LeaderDispatcher.squadsToken(mask)));
        assertEquals("0elytramacer,3", LeaderDispatcher.squadsToken(LAW, mask));
        // 写出时跳过旧编号 0、保留位和其他阵营的池；仍保存实际选择的池
        SquadScope ghosts = SquadScope.of(List.of(0, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, Squad.AUXILIARIES, 7));
        assertEquals("0s,0g,0c,0w,0wraith_spear,0wraith_cart,0slicee,0underscore,7", LeaderDispatcher.squadsToken("null", ghosts));
        assertEquals(SquadScope.of(List.of(28, 29, 30, 31, 32, 33, 36, 37, 7)),
                LeaderDispatcher.parseSquads("null", LeaderDispatcher.squadsToken("null", ghosts)));
        assertEquals("all", LeaderDispatcher.squadsToken(LAW, LeaderDispatcher.ALL_SQUADS));
        assertEquals("未编队：Elytramacer、第3队", LeaderDispatcher.squadsLabel(LAW, mask));
    }

    @Test void auxiliaryGroupUsesTheSameStableAccountSlotsInEachArmy() {
        // 64 Morr0w、65 OrionCat、69 Purpled 退役（作者 11-20 起上了 LAW 名单）；75 SpokeIsHere（Law 决战 kit 不在任何名单上）
        var oldSlots = java.util.stream.IntStream.concat(java.util.stream.IntStream.rangeClosed(49, 71).filter(n -> n != 64 && n != 65 && n != 69), java.util.stream.IntStream.of(75));
        var importedSlots = java.util.stream.IntStream.range(77, Squad.COUNT).filter(n -> io.github.noncontextual.playerecho.kits.Kits.auxiliarySquads().containsValue(n));
        int[] slots = java.util.stream.IntStream.concat(oldSlots, importedSlots).toArray();
        assertArrayEquals(slots, LeaderDispatcher.parseSquad(LAW, "0aux"));
        assertArrayEquals(slots, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0外援"));
        assertFalse(Squad.exists(LAW, 48));
        assertEquals(62, Squad.auxiliaryPool("marlowww"));
        assertEquals(-1, Squad.auxiliaryPool("morr0w"));
        assertEquals(64, Squad.accountSlot("morr0w"));
        assertEquals("Wemmbu", Squad.auxiliaryAccount(71));
        assertEquals("未编队：Wemmbu", Squad.poolName(LAW, 71));
        assertEquals(71, Squad.poolOf(LeaderArmy.ROOT_KEYED, "0aux:WeMmBu"));
        SquadScope high = LeaderDispatcher.parseSquads(LeaderArmy.ROOT_KEYED, "0aux:marlowww,0aux:wemmbu,0aux:truoriginal,1");
        assertEquals(SquadScope.of(java.util.Set.of(1, 62, 71, 156)), high);
        assertFalse(high.contains(0) || high.contains(7) || high.contains(48));
        assertEquals(high, LeaderDispatcher.parseSquads(LAW, LeaderDispatcher.squadsToken(LAW, high)));
    }

    @Test void aTemplateCountsOtherFactionsRanksByKey() {
        UnitRank lawman = NullArmy.Rank.byKey(LAW, "lawman"), commander = NullArmy.Rank.byKey(LAW, "elite");
        var t = RosterFixtures.with(RosterFixtures.with(new SquadTemplates.Template("patrol", java.util.List.of(Positions.named("Deputy_Ace"))), lawman, 6), commander, 1);
        assertEquals(6, t.count(lawman));
        assertEquals(1, t.count(commander));
        assertEquals(0, t.count(NullArmy.Rank.COMMANDER));
        assertEquals(8, t.total());
        assertEquals(Map.of("lawman", 6, "elite", 1), t.positions().stream().filter(p -> p.troop() != null).collect(java.util.stream.Collectors.toMap(p -> p.troop(), p -> p.count())));
        assertEquals(t, RosterFixtures.of(t.json()));
        assertNull(SquadTemplates.check(t, LAW));
        assertEquals("Elite 1、Lawman 6、Deputy_Ace", t.summary(LAW));
        // NULL 的模板写出来和以前逐字相同（没有 counts 键）；数字段在别的阵营的模板里必须是 0
        var nul = new SquadTemplates.Template("old", java.util.List.of(Position.troop("soldier", 5), Position.troop("general", 1), Position.troop("commander", 1)));
        assertFalse(nul.json().has("counts"));
        assertEquals(nul, RosterFixtures.with(nul, NullArmy.Rank.SOLDIER, 5));
        assertEquals(8, RosterFixtures.with(RosterFixtures.with(nul, NullArmy.Rank.WRAITH, 2), NullArmy.Rank.GENERAL, 0).total());
        assertNotNull(SquadTemplates.check(nul, LAW));
        assertNotNull(SquadTemplates.check(new SquadTemplates.Template("x", java.util.List.of(Position.troop("soldier", 2))), LAW));
        assertNull(SquadTemplates.check(nul, "null"));
    }

    @Test void generationCountsOfOtherFactionsAreStoredBesideTheNullFields() {
        var s = new StrikeSettings();
        // 空的不写：NULL 军的那一份与以前逐字相同
        assertFalse(StrikeStore.toJson(s).has("counts") || StrikeStore.toJson(s).has("persons"));
        UnitRank[] law = NullArmy.Rank.roster(LAW);
        s.setCount(law[0], 4);
        s.setCount(law[2], 2);
        s.toggle(Positions.named("SargeLAW"), true);
        s.setCount(NullArmy.Rank.SOLDIER, 3);
        s.toggle(Positions.named("slicee"), true);
        assertEquals(3, s.count(NullArmy.Rank.SOLDIER));
        assertTrue((s.quantity("slicee") > 0));
        assertEquals(4, s.count(law[0]));
        assertEquals(2, s.count(law[2]));
        assertEquals(1, s.quantity("SargeLAW"));
        var era = FactionDefs.era(LAW, null);
        assertEquals("lettuce", era.id());
        // LAW 的时期只数 LAW 的兵种和人物；NULL 的时期只数 NULL 的
        assertEquals(11, GenerationDraft.requested(s, era));
        assertEquals(11, GenerationDraft.requested(s, FactionDefs.era("null", "spoke")));
        var back = StrikeStore.fromJson(StrikeStore.toJson(s));
        assertEquals(s.positions, back.positions);
        assertEquals(11, GenerationDraft.requested(back, era));
        var copy = new StrikeSettings();
        copy.copyGenerationFrom(s);
        assertEquals(11, GenerationDraft.requested(copy, era));
        copy.clearGeneration();
        assertEquals(0, GenerationDraft.requested(copy, era) + GenerationDraft.requested(copy, FactionDefs.era("null", "spoke")));
        s.setCount(law[0], 0);
        assertEquals(0, s.count(law[0]));
    }

    @Test void lawPersonsComeFromTheFactionFile() {
        var law = SquadPersons.of(LAW);
        assertEquals(List.of("Deputy_Ace", "SargeLAW", "SargeRaxby", "the_Oroboros", "TheG0DofWar", "Purpled", "OrionCat", "Morr0w"), law.stream().map(SquadPersons.Person::id).toList());
        for (var p : law) {
            assertEquals(p.id(), p.name());
            assertEquals(EntryFixtures.preset(p.spec().bot(), null, null, null, 2).profile(), p.spec().profile());
            assertEquals("person:" + p.id(), p.spec().kit());
            assertFalse(p.spec().placement().standalone() || p.spec().nullSkin());
            assertTrue(FactionDefs.era(LAW, null).hasPerson(p.id()));
            assertFalse(FactionDefs.era("null", "spoke").hasPerson(p.id()));
        }
        assertEquals(List.of("slicee", "underscore"), SquadPersons.of("null").stream().map(SquadPersons.Person::id).toList());
        assertSame(SquadPersons.SLICEE, SquadPersons.byId("slicee").spec());
        assertEquals(List.of("law:LettuceK"), FactionDefs.era(LAW, null).leaderKits());
        assertEquals(LAW, FactionDefs.leaderKitOwner("law:LettuceK").faction());
        assertEquals("null", FactionDefs.leaderKitOwner("null:JamatoP").faction());
        assertNull(FactionDefs.leaderKitOwner("law:lawman"));
        assertEquals("law:grunt", FactionDefs.era(LAW, null).roster().get("grunt"));
    }

    @Test void theTwoHornsDifferInSpacingAndReveal() {
        var ponder = FactionDefs.horn(LAW);
        assertEquals(new FactionDefs.HornDef("ponder", "沉思号角", "minecraft:ponder_goat_horn", 6, 3, "auto", false, 0, 0, 200), ponder);
        assertSame(FactionDefs.DREAM, FactionDefs.horn("null"));
        assertSame(FactionDefs.DREAM, FactionDefs.horn("no_such_faction"));
        assertTrue(ponder.auto() && !FactionDefs.DREAM.auto() && FactionDefs.DREAM.call());
        // 簇中心距 = 2 × 12 + 间隔；想象号角的 24 个簇与改前相同
        assertEquals(StealthSites.CLUSTERS.size(), StealthSites.clusters(1, 2).size());
        for (int i = 0; i < StealthSites.CLUSTERS.size(); i++) assertArrayEquals(StealthSites.CLUSTERS.get(i), StealthSites.clusters(1, 2).get(i));
        var wide = StealthSites.clusters(4, 3);
        assertEquals(48, wide.size());
        for (int[] c : wide) assertTrue(c[0] % 28 == 0 && c[1] % 28 == 0 && (c[0] != 0 || c[1] != 0));
    }

    @Test void theRepertoireTableHasAFactionLayer() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var canon = Repertoire.of("canon");
        // LAW 的 elytramacer 在「原剧」下不叠任何层；NULL 的指挥官叠
        var macer = reg.unit(LAW, "elytramacer");
        assertSame(macer, Repertoire.apply(macer, LAW, "elytramacer", canon));
        var commander = reg.unit("null", "commander");
        assertNotSame(commander, Repertoire.apply(commander, "null", "commander", canon));
        // 同键的 LAW commander 不吃 NULL 那一节
        var lawCommander = reg.unit(LAW, "elite");
        assertSame(lawCommander, Repertoire.apply(lawCommander, LAW, "elite", canon));
        assertSame(commander, Repertoire.apply(commander, "no_such_faction", "commander", canon));
        assertEquals(List.of("canon", "full"), Repertoire.OPTIONS.stream().map(Repertoire.Option::id).toList());
        assertEquals("原剧", canon.label());
        assertEquals(List.of("law/elytramacer", "law", "defaults"), macer.chain);
    }
}
