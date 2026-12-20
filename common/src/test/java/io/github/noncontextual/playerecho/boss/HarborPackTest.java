package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.NameRules;
import io.github.noncontextual.playerecho.army.PackArmies;
import io.github.noncontextual.playerecho.army.PackDefs;
import io.github.noncontextual.playerecho.army.PackFixture;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * protocols_1217 §6 导入即用：示例包 harbor（testFixtures/resources/datapacks/harbor，按数据包目录读）加载后，
 * 军队、领袖召唤计划、编制批量生成、生成、各目录与补全都看得到，不需要别的步骤；卸包（重载成空）后全部消失
 */
class HarborPackTest {
    static final String ARMY = "harbor:port", LEADER = "harborcaptain", SQUAD = "harbor:pier";

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void clear() {
        PackFixture.clear();
    }

    private static void load() {
        assertEquals(List.of(), PackFixture.load("harbor"));
    }

    @Test void everyTypeOfTheExamplePackIsRead() {
        var sources = PackFixture.sources("harbor");
        var byDir = new TreeMap<String, Integer>();
        for (var s : sources) byDir.merge(s.table().key(), 1, Integer::sum);
        assertEquals(Map.of("bots", 3, "styles", 1, "proficiencies", 1, "nameRules", 1, "squads", 1, "factions", 1, "generations", 1), byDir);
    }

    @Test void armyResolves() {
        load();
        assertTrue(ContentRegistry.packArmyIds().contains(ARMY));
        assertFalse(ContentRegistry.get().factionIds().contains(ARMY), "内置军队集合（命令树、行为层）不变");
        assertEquals("港务队", FactionDefs.label(ARMY));
        assertEquals(List.of(LEADER), FactionDefs.leaderIds(ARMY));
        var token = FactionDefs.token(ARMY);
        assertEquals("minecraft:shield", token.item());
        assertEquals("港务队信物", token.name());
        assertEquals("sneakUse", token.open());
        assertTrue(Abilities.offered(ARMY, Abilities.NETHER_GATE));
        assertTrue(Abilities.offered(ARMY, Abilities.TNT_MINECART));
        assertFalse(Abilities.offered(ARMY, Abilities.WITHER_CANNON));
        var leader = FactionDefs.leader(ARMY, LEADER);
        assertEquals("harbor:captain", leader.bot());
        assertEquals(List.of(SQUAD), leader.squads());
        assertEquals(List.of("HarborCaptain", "Harbor"), leader.aliases());
        // 领袖 kit 取军队已校验的 leaderKits（preset:troop:null_general.spoke），不是把 Bot 键截掉 7 个字符（"captain"）
        assertEquals(List.of("troop:null_general.spoke"), leader.leaderKits());
        assertNull(FactionDefs.leaderKitOwner("troop:null_general.spoke"), "a pack army does not take over a built-in kit");
        assertFalse(io.github.noncontextual.playerecho.kits.KitIssue.isTokenOnlyKit("troop:null_general.spoke"));
    }

    /** 同 SummonPlanSnapshotTest 的取法：FactionTemplateLoader → BossSummons.spec → Positions */
    @Test void leaderSummonPlanResolves() {
        load();
        FactionTemplate t = FactionTemplateLoader.builtin(LEADER);
        assertNotNull(t);
        assertTrue(FactionTemplateLoader.pack(t));
        assertEquals(ARMY, t.army());
        assertEquals("HarborCaptain", t.name());
        assertEquals(List.of("Harbor"), t.aliases());
        assertEquals(1 + 6 + 2, t.size(), "领袖 + front 6 + eye 2；count 0 的 spare 行不进计划");
        var spec = BossSummons.spec(LEADER);
        assertEquals(ARMY, spec.army());
        assertEquals("HarborCaptain", spec.leaderName());
        assertEquals(List.of("tntMinecart"), spec.recipes(), "门技能不是配方（ontology §9）");
        assertEquals("pairs", spec.deploy());
        assertEquals(4, spec.gates());
        assertEquals(64.0, spec.targetRadius());
        assertEquals(5.0, spec.front());
        assertEquals(Map.of("front", 3, "eye", 2), spec.allocation(false));
        assertEquals(Map.of("front", 2), spec.allocation(true), "首批待命 = min(6 − 3, ⌈1.5 × 3⌉ − 3)（ontology §9.4）");
        List<String> rows = new ArrayList<>();
        SummonPlanSnapshotTest.template(rows, t);
        SummonPlanSnapshotTest.faction(rows, ARMY);
        assertTrue(rows.contains("summon/" + LEADER + "\tarmy\t" + ARMY + " host=" + ARMY), String.join("\n", rows));
        assertTrue(rows.stream().anyMatch(r -> r.startsWith("summon/" + LEADER + "/s0\trow/lead\tbot=harbor:captain count=1")), String.join("\n", rows));
        assertTrue(rows.stream().anyMatch(r -> r.startsWith("summon/" + LEADER + "/s0\trow/front\tbot=harbor:guard count=6 field=3")), String.join("\n", rows));
        assertTrue(rows.contains("faction/" + ARMY + "\tleaders\t[" + LEADER + "]"), String.join("\n", rows));
    }

    @Test void summonCommandAndAliasesSeeTheLeader() {
        load();
        assertTrue(JamatoBoss.kinds().stream().anyMatch(k -> k.name().equals("HarborCaptain") && k.id().equals(LEADER)), "补全");
        assertEquals(LEADER, JamatoBoss.resolve("harbor").id());
        assertEquals(LEADER, JamatoBoss.resolve("HARBORCAPTAIN").id());
    }

    @Test void squadBatchSpawnPlanResolves() {
        load();
        assertTrue(PackArmies.squadRefs().contains(SQUAD), "bot squad 补全");
        assertTrue(PackArmies.squadRefs().contains("preset:nether/clownpierce"), "内置编制也能单独生成");
        var plan = PackArmies.plan(SQUAD, Players.Entries.NONE, n -> n.equals("Dockhand"), Rng.seeded(7));
        assertNull(plan.problem());
        assertEquals(8, plan.spawns().size());
        assertEquals(6, plan.spawns().stream().filter(s -> s.bot().equals("harbor:guard")).count());
        assertEquals(2, plan.spawns().stream().filter(s -> s.bot().equals("harbor:watch")).count());
        var names = new HashSet<String>();
        for (var s : plan.spawns()) assertTrue(names.add(s.name().toLowerCase(java.util.Locale.ROOT)), "本批不重名：" + s.name());
        assertFalse(names.contains("dockhand"), "避开已占用的名字");
        // 池里 3 个名字（Dockhand 已占用）用完后改用 smp，不加数字后缀
        for (var s : plan.spawns())
            if (s.bot().equals("harbor:guard")) assertFalse(s.name().matches("(Dockhand|Porter|Stevedore)\\d+"), s.name());
        assertTrue(plan.spawns().stream().filter(s -> s.name().matches("Porter|Stevedore")).count() <= 2);
        assertEquals("没有这个编制：harbor:nowhere", PackArmies.plan("harbor:nowhere", Players.Entries.NONE, n -> false, Rng.seeded(1)).problem());
    }

    @Test void generationAndAllReferencesResolve() {
        load();
        var gen = PackDefs.generation("harbor:shift");
        assertEquals("码头换班", gen.get("name").getAsString());
        assertEquals(SQUAD, gen.getAsJsonArray("squads").get(0).getAsString());
        assertEquals("veteran", gen.get("difficulty").getAsString());
        var none = Players.Entries.NONE;
        for (String bot : List.of("harbor:captain", "harbor:guard", "harbor:watch"))
            assertNull(none.problem(Players.player(null, bot)), bot);
        assertInstanceOf(NameRules.Pool.class, none.rule("harbor:dockhands"));
        assertNotNull(FactionDefs.squadFile(SQUAD));
    }

    /** 四个目录页（PanelCatalog.rows = PresetCatalog.catalog = presets + 本人自建，再按组筛）、军队页（FactionPanel：builtins + pack 筛选） */
    @Test void appearsInEveryCatalogThePagesUse() {
        load();
        Map<EntryStore.Table<?>, List<String>> want = Map.of(EntryStore.BOTS, List.of("harbor:captain", "harbor:guard", "harbor:watch"),
                EntryStore.STYLES, List.of("harbor:patrol"), EntryStore.PROFICIENCIES, List.of("harbor:trained"), EntryStore.RULES, List.of("harbor:dockhands"));
        want.forEach((t, refs) -> {
            var pack = PresetCatalog.presets(t).stream().filter(e -> e.matches(PresetCatalog.Entry.PACK)).map(e -> e.key().id()).toList();
            assertEquals(refs, pack, t.key());
        });
        assertTrue(FactionTemplateLoader.builtins().stream().anyMatch(t -> t.id().equals(LEADER) && FactionTemplateLoader.pack(t)), "军队页、召唤面板、生成页「套用」");
        assertTrue(FactionTemplateLoader.presets().stream().noneMatch(t -> t.id().equals(LEADER)));
    }

    @Test void unloadingRemovesEverything() {
        load();
        PackFixture.clear();
        assertNull(FactionTemplateLoader.builtin(LEADER));
        assertNull(JamatoBoss.resolve("Harbor"));
        assertFalse(PackArmies.squadRefs().contains(SQUAD));
        assertTrue(PresetCatalog.presets(EntryStore.BOTS).stream().noneMatch(e -> e.key().id().startsWith("harbor:")));
        assertNull(BossSummons.spec(LEADER));
    }
}
