package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.RosterFixtures;
import io.github.noncontextual.playerecho.army.EntryFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.deploy.StealthSites;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.army.TroopFixture;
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
        TroopFixture[] nul = TroopFixture.values();
        var spear = TroopFixture.byKey(LeaderArmy.ROOT_KEYED, "wraith_spear");
        var cart = TroopFixture.byKey(LeaderArmy.ROOT_KEYED, "wraith_cart");
        assertArrayEquals(new TroopFixture[]{TroopFixture.SOLDIER, TroopFixture.GENERAL, TroopFixture.COMMANDER,
                TroopFixture.WRAITH, spear, cart}, nul);
        for (int i = 0; i < 4; i++) assertEquals(i, nul[i].ordinal());
        // 存档里的写法（补给任务记录的 rank）与原来的枚举名相同
        assertEquals(List.of("SOLDIER", "GENERAL", "COMMANDER", "WRAITH", "WRAITH_SPEAR", "WRAITH_CART"), java.util.Arrays.stream(nul).map(TroopFixture::name).toList());
        assertSame(TroopFixture.GENERAL, TroopFixture.byKey(LeaderArmy.ROOT_KEYED, "general"));
        assertNull(TroopFixture.byKey(LeaderArmy.ROOT_KEYED, "lawman"));
        assertEquals(List.of("alnum", "underscored", "letters", "troop:null_wraith.made", "troop:null_wraith.made", "troop:null_wraith.made"), java.util.Arrays.stream(nul).map(r -> r.naming).toList());
        assertTrue(Positions.letters(null, Position.bot(TroopFixture.COMMANDER.bot, 1)) && !io.github.noncontextual.playerecho.army.PresetCatalog.bots().get(TroopFixture.WRAITH.bot).traits().tokenBound());
        assertFalse(Positions.letters(null, Position.bot(TroopFixture.GENERAL.bot, 1)));
        assertEquals(java.util.stream.Stream.of(TroopFixture.COMMANDER, cart, spear, TroopFixture.WRAITH, TroopFixture.GENERAL, TroopFixture.SOLDIER).map(r -> r.family).toList(),
                SquadTemplates.spawnOrder("null"));
        // 没有阵营文件的军队 id 用 NULL 的那几行（同一批实例）
        assertArrayEquals(TroopFixture.roster("null"), TroopFixture.roster("no_such_faction"));
    }

    @Test void theLawRosterIsItsOwnFourRows() {
        TroopFixture[] law = TroopFixture.roster(LAW);
        assertEquals(List.of("grunt", "lawman", "elite", "elytramacer"), java.util.Arrays.stream(law).map(r -> r.key).toList());
        for (int i = 0; i < 4; i++) {
            assertEquals(i, law[i].ordinal());
            assertEquals(LAW, law[i].faction);
            assertEquals(28 + i, TroopFixture.pool(law[i]));
        }
        assertSame(TroopFixture.COMMANDER, TroopFixture.byKey("null", "commander"));
        assertFalse(Positions.letters(null, Position.bot(law[2].bot, 1)));
        assertEquals(java.util.stream.Stream.of(law[1], law[3], law[2], law[0]).map(r -> r.family).toList(), SquadTemplates.spawnOrder(LAW));
        // 池表由 roster 生成：首字母不唯一的兵种用整个键
        assertArrayEquals(new int[]{28, 29, 30, 31, 38}, java.util.Arrays.copyOf(Squad.poolNos(LAW), 5));
        // 别的阵营的写法不和 NULL 池表里的写法相同：commander 写 0commander，不写 0c
        assertEquals(List.of("0grunt", "0l", "0elite", "0elytramacer", "0Deputy_Ace", "0SargeLAW", "0SargeRaxby", "0the_Oroboros", "0TheG0DofWar", "0Purpled"),
                Squad.pools(LAW).stream().limit(10).map(p -> p.aliases().getFirst()).toList());
        // 显示名写法（0士兵、0Wraith）随兵种表删去（ontology §8 第 4 步）；首字母与整个键照旧
        assertEquals(List.of(List.of("0s"), List.of("0g"), List.of("0c"), List.of("0w", "0wraith"),
                        List.of("0wraith_spear"), List.of("0wraith_cart"), List.of("0slicee"), List.of("0underscore")),
                Squad.POOL_LIST.stream().limit(8).map(Squad.Pool::aliases).toList());
        assertEquals("未编队：" + TroopFixture.byKey(LAW, "elytramacer").label, Squad.poolName(LAW, 31));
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
        assertEquals(mask, SquadSelectors.parseSquads(LAW, SquadSelectors.squadsToken(mask)));
        assertEquals("0elytramacer,3", SquadSelectors.squadsToken(LAW, mask));
        // 写出时跳过旧编号 0、保留位和其他阵营的池；仍保存实际选择的池
        SquadScope ghosts = SquadScope.of(List.of(0, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, Squad.AUXILIARIES, 7));
        assertEquals("0s,0g,0c,0w,0wraith_spear,0wraith_cart,0slicee,0underscore,7", SquadSelectors.squadsToken("null", ghosts));
        assertEquals(SquadScope.of(List.of(28, 29, 30, 31, 32, 33, 36, 37, 7)),
                SquadSelectors.parseSquads("null", SquadSelectors.squadsToken("null", ghosts)));
        assertEquals("all", SquadSelectors.squadsToken(LAW, SquadSelectors.ALL_SQUADS));
        assertEquals("未编队：" + TroopFixture.byKey(LAW, "elytramacer").label + "、第3队", SquadSelectors.squadsLabel(LAW, mask));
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
        SquadScope high = SquadSelectors.parseSquads(LeaderArmy.ROOT_KEYED, "0aux:marlowww,0aux:wemmbu,0aux:truoriginal,1");
        assertEquals(SquadScope.of(java.util.Set.of(1, 62, 71, 156)), high);
        assertFalse(high.contains(0) || high.contains(7) || high.contains(48));
        assertEquals(high, SquadSelectors.parseSquads(LAW, SquadSelectors.squadsToken(LAW, high)));
    }

    @Test void aTemplateCountsOtherFactionsRanksByKey() {
        TroopFixture lawman = TroopFixture.byKey(LAW, "lawman"), commander = TroopFixture.byKey(LAW, "elite");
        var t = RosterFixtures.with(RosterFixtures.with(new SquadTemplates.Template("patrol", java.util.List.of(Positions.named("Deputy_Ace"))), lawman, 6), commander, 1);
        assertEquals(6, t.count(lawman.bot));
        assertEquals(1, t.count(commander.bot));
        assertEquals(0, t.count(TroopFixture.COMMANDER.bot));
        assertEquals(8, t.total());
        assertEquals(Map.of("lawman", 6, "elite", 1), t.positions().stream().filter(p -> io.github.noncontextual.playerecho.army.TroopFixture.key(p) != null).collect(java.util.stream.Collectors.toMap(p -> io.github.noncontextual.playerecho.army.TroopFixture.key(p), p -> p.count())));
        assertEquals(t, RosterFixtures.of(t.json()));
        assertNull(SquadTemplates.check(t, LAW));
        assertEquals(lawman.label + " 6、" + commander.label + " 1、Deputy_Ace", t.summary(LAW));
        // NULL 的模板写出来和以前逐字相同（没有 counts 键）；数字段在别的阵营的模板里必须是 0
        var nul = new SquadTemplates.Template("old", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 5), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 1), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "commander").bot, 1)));
        assertFalse(nul.json().has("counts"));
        assertEquals(nul, RosterFixtures.with(nul, TroopFixture.SOLDIER, 5));
        assertEquals(8, RosterFixtures.with(RosterFixtures.with(nul, TroopFixture.WRAITH, 2), TroopFixture.GENERAL, 0).total());
        // 行只写 Bot（ontology §1.3）：别的军队的兵种 Bot 也能进模板，不再按兵种表拒
        assertNull(SquadTemplates.check(nul, LAW));
        assertNull(SquadTemplates.check(nul, "null"));
    }

    @Test void generationCountsOfOtherFactionsAreStoredBesideTheNullFields() {
        var s = new StrikeSettings();
        // 空的不写：NULL 军的那一份与以前逐字相同
        assertFalse(StrikeStore.toJson(s).has("counts") || StrikeStore.toJson(s).has("persons"));
        TroopFixture[] law = TroopFixture.roster(LAW);
        s.setCount(law[0].bot, 4);
        s.setCount(law[2].bot, 2);
        s.toggle(Positions.named("SargeLAW"), true);
        s.setCount(TroopFixture.SOLDIER.bot, 3);
        s.toggle(Positions.named("slicee"), true);
        assertEquals(3, s.count(TroopFixture.SOLDIER.bot));
        assertTrue((s.quantity("slicee") > 0));
        assertEquals(4, s.count(law[0].bot));
        assertEquals(2, s.count(law[2].bot));
        assertEquals(1, s.quantity("SargeLAW"));
        var era = FactionDefs.leader(LAW, null);
        assertEquals("lettucek", era.id());
        // LAW 的时期只数 LAW 的兵种和人物；NULL 的时期只数 NULL 的
        assertEquals(11, GenerationDraft.requested(s));
        assertEquals(11, GenerationDraft.requested(s));
        var back = StrikeStore.fromJson(StrikeStore.toJson(s));
        assertEquals(s.positions, back.positions);
        assertEquals(11, GenerationDraft.requested(back));
        var copy = new StrikeSettings();
        copy.copyGenerationFrom(s);
        assertEquals(11, GenerationDraft.requested(copy));
        copy.clearGeneration();
        assertEquals(0, GenerationDraft.requested(copy));
        s.setCount(law[0].bot, 0);
        assertEquals(0, s.count(law[0].bot));
    }

    @Test void lawPersonsComeFromTheFactionFile() {
        var law = SquadPersons.of(LAW);
        assertEquals(List.of("Deputy_Ace", "SargeLAW", "SargeRaxby", "the_Oroboros", "TheG0DofWar", "Purpled", "OrionCat", "Morr0w"), law.stream().map(SquadPersons.Person::id).toList());
        for (var p : law) {
            assertEquals(io.github.noncontextual.playerecho.kits.PresetDefs.accountName(p.id()), p.name());
            assertEquals(EntryFixtures.preset(p.spec().bot(), null, null, null, 2).profile(), p.spec().profile());
            assertEquals("person:" + p.id(), io.github.noncontextual.playerecho.kits.KitIds.family(p.spec().kit()));
            assertFalse(p.spec().placement().standalone() || p.spec().nullSkin());
            assertTrue(FactionDefs.leader(LAW, null).hasPerson(p.id()));
            assertFalse(FactionDefs.leader("null", "spokeishere").hasPerson(p.id()));
        }
        assertEquals(List.of("slicee", "underscore", "NITENLY"), SquadPersons.of("null").stream().map(SquadPersons.Person::id).toList());
        assertSame(SquadPersons.byId("slicee").spec(), SquadPersons.byId("slicee").spec());
        assertEquals(List.of("person:LettuceK.law_leader"), FactionDefs.leader(LAW, null).leaderKits());
        assertEquals(LAW, FactionDefs.leaderKitOwner("person:LettuceK.law_leader").faction());
        assertEquals("null", FactionDefs.leaderKitOwner("person:JamatoP.null_leader").faction());
        assertNull(FactionDefs.leaderKitOwner("troop:law_lawman.lettuce"));
        assertEquals("troop:law_grunt.lettuce", TroopFixture.byKey(LAW, "grunt").bot.substring("preset:".length()));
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
