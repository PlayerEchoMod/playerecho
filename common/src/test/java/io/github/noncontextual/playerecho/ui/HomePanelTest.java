package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderArmyFile;
import io.github.noncontextual.playerecho.army.PackFixture;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.boss.HumanMaintain;
import io.github.noncontextual.playerecho.deploy.GateSkills;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static io.github.noncontextual.playerecho.ui.HomeModel.Dest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * pecho_ui_1214 §3 主面板（6 行，12-19 作者摆的版式）：14 格各去哪一页；各目录列出示例包 harbor（protocols_1217 §6 导入即用）；
 * ontology §9.4 真人首领的维持在场数改了落盘、待命数跟着重算
 */
class HomePanelTest {
    private static final Path UI = Path.of("common/src/main/java/io/github/noncontextual/playerecho/ui");

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void clear() {
        PackFixture.clear();
        LeaderArmy.clearAll();
        io.github.noncontextual.playerecho.world.WorldState.root().remove(LeaderArmy.PRESET_KEY);
    }

    // ---------------- 格位 ----------------

    @Test void mainAndAdvancedGrids() {
        HomeModel.Dest[][] main = {
                {null, null, null, null, null, null, null, null, null},
                {null, KIT, LEADER, ITEMS, SPAR, SUMMON, DEV, ADVANCED, null},
                {null, null, null, null, null, null, null, null, null}};
        assertEquals(3, HomeModel.ROWS);
        for (int r = 0; r < main.length; r++)
            for (int c = 0; c < 9; c++) assertEquals(main[r][c], HomeModel.at(r * 9 + c), "main row " + (r + 1) + " col " + c);
        HomeModel.Dest[][] adv = {
                {null, null, null, null, null, null, null, null, null},
                {null, BOT, null, null, SQUADS, null, null, ARMIES, null},
                {null, ID, null, SKIN, null, PROFICIENCY, null, PREFERENCE, null},
                {null, TRAITS, null, ABILITIES, null, null, null, null, null},
                {null, null, null, null, null, null, null, null, null},
                {null, null, null, null, null, null, null, null, null}};
        assertEquals(6, HomeModel.ADVANCED_ROWS);
        for (int r = 0; r < adv.length; r++)
            for (int c = 0; c < 9; c++) assertEquals(adv[r][c], HomeModel.at(r * 9 + c, true), "adv row " + (r + 1) + " col " + c);
        assertEquals(16, HomeModel.Dest.values().length);
    }

    @Test void eachSlotOpensItsPage() throws Exception {
        Map<HomeModel.Dest, Class<?>> want = new java.util.EnumMap<>(HomeModel.Dest.class);
        want.put(KIT, KitPanel.class);
        want.put(LEADER, SpecialItemsPanel.class);
        want.put(SUMMON, SummonPanel.class);
        want.put(SPAR, SparPage.class);
        want.put(ITEMS, SpecialItemsPanel.class);
        want.put(DEV, StrikePanel.class);
        want.put(ADVANCED, EntryPanel.class);
        want.put(PROFICIENCY, ProficiencyPanel.class);
        want.put(PREFERENCE, StylePanel.class);
        want.put(BOT, BotPanel.class);
        want.put(ARMIES, FactionPanel.class);
        Map<HomeModel.Dest, HomeCatalogs.Kind> catalogs = Map.of(SKIN, HomeCatalogs.Kind.SKINS, ID, HomeCatalogs.Kind.NAMES, TRAITS, HomeCatalogs.Kind.TRAITS,
                ABILITIES, HomeCatalogs.Kind.ABILITIES, SQUADS, HomeCatalogs.Kind.SQUADS);
        catalogs.keySet().forEach(d -> want.put(d, HomeCatalogPage.class));
        for (var d : HomeModel.Dest.values()) {
            assertEquals(want.get(d), d.page, d.name());
            assertEquals(catalogs.get(d), d.catalog, d.name());
        }
        // EntryPanel.go 的每个 case 打开的就是 Dest.page
        String src = Files.readString(UI.resolve("EntryPanel.java"));
        String go = src.substring(src.indexOf("static void go("));
        var cases = Pattern.compile("case ([A-Z_, ]+) -> (\\w+)").matcher(go);
        Map<HomeModel.Dest, String> opened = new HashMap<>();
        while (cases.find()) for (String n : cases.group(1).split(",\\s*")) opened.put(HomeModel.Dest.valueOf(n.trim()), cases.group(2));
        assertEquals(HomeModel.Dest.values().length, opened.size(), go);
        opened.forEach((d, call) -> {
            assertEquals(d.page.getSimpleName(), call, d.name());
        });
        assertTrue(src.contains("SpecialItemsPanel.openTokens(p)") && !src.contains("DEV_LEADER"), "成为领袖列各军队的信物，Dev 图腾在开发者面板");
        assertTrue(src.contains("MenuType.GENERIC_9x3") && src.contains("MenuType.GENERIC_9x6"), "主面板 3 行、高级页 6 行");
    }

    /** 旧 6 格主面板（11 / 13 / 15 / 29 / 31 / 33）的代码已删 */
    @Test void oldSixCellLayoutIsGone() throws Exception {
        String src = Files.readString(UI.resolve("EntryPanel.java"));
        for (String gone : List.of("STYLE = 13", "FACTION = 31", "SUMMON = 33", "int[] SLOTS", "\"example\"", "home.\" + key(slot)"))
            assertFalse(src.contains(gone), gone);
    }

    // ---------------- 目录列出数据包 ----------------

    @Test void everyCatalogListsTheHarborPack() {
        assertEquals(List.of(), PackFixture.load("harbor"));
        int pack = PanelCatalog.FILTER_KEYS.indexOf("pack");
        // 31 Bot、14 熟练度、16 偏好（PanelCatalog.rows，数据包一档只剩数据包）
        Map<EntryStore.Table<?>, List<String>> lists = Map.of(EntryStore.BOTS, List.of("harbor:captain", "harbor:guard", "harbor:watch"),
                EntryStore.STYLES, List.of("harbor:patrol"), EntryStore.PROFICIENCIES, List.of("harbor:trained"));
        lists.forEach((t, refs) -> {
            assertEquals(refs, PanelCatalog.rows((UUID) null, t, pack, false).stream().map(e -> e.key().id()).toList(), t.key());
            assertTrue(PanelCatalog.rows((UUID) null, t, 0, false).stream().map(e -> e.key().id()).toList().containsAll(refs), t.key() + " 全部");
        });
        // 12 ID、19 其他属性
        assertEquals(List.of("harbor:dockhands"), refs(HomeCatalogs.Kind.NAMES, pack));
        assertEquals(List.of("harbor:captain", "harbor:guard", "harbor:watch"), refs(HomeCatalogs.Kind.TRAITS, pack));
        var watch = HomeCatalogs.rows(HomeCatalogs.Kind.TRAITS, null, pack).stream().filter(r -> r.key().id().equals("harbor:watch")).findFirst().orElseThrow();
        assertTrue(watch.lines().stream().anyMatch(l -> l.startsWith("首领信物触发时，是否坠入虚空：")), watch.lines().toString());
        // 37 编制：按军队 / 命名空间折叠
        int packSource = HomeCatalogs.SOURCE_FILTERS.indexOf(HomeCatalogs.PACK);
        assertEquals(List.of("harbor:pier"), refs(HomeCatalogs.Kind.SQUADS, packSource));
        assertEquals("harbor", HomeCatalogs.squadFold("harbor:pier"));
        assertEquals("preset:nether", HomeCatalogs.squadFold("preset:nether/clownpierce"));
        assertTrue(refs(HomeCatalogs.Kind.SQUADS, 0).contains("preset:nether/clownpierce"), "内置编制也在");
        var pier = HomeCatalogs.rows(HomeCatalogs.Kind.SQUADS, null, packSource).getFirst();
        assertTrue(pier.lines().stream().anyMatch(l -> l.startsWith("front：码头卫兵，总数 6，同时在场 3")), pier.lines().toString());
        // 21 特殊技能：地狱门一行列出数据包军队
        var gate = HomeCatalogs.rows(HomeCatalogs.Kind.ABILITIES, null, 0).stream().filter(r -> r.key().id().equals("ability:netherGate")).findFirst().orElseThrow();
        assertTrue(gate.lines().stream().anyMatch(l -> l.startsWith("已启用这项能力的军队：") && l.contains("港务队")), gate.lines().toString());
        // 40 军队（FactionPanel 数据包一档）、5 生成敌军（同一份 FactionTemplateLoader.builtins）
        assertTrue(FactionPanel.rows(UUID.randomUUID(), 3, false).stream().anyMatch(t -> t.id().equals("harborcaptain")));
        // 审计：没有 Bot 领袖的数据包军队也在目录里（只读卡），选择模式不列
        var sources = new java.util.ArrayList<>(PackFixture.sources("harbor"));
        sources.add(new io.github.noncontextual.playerecho.army.PackDefs.Source("harbor", io.github.noncontextual.playerecho.army.PackArmies.FACTIONS, "harbor:crew",
                "{\"format\":1,\"name\":\"船员\",\"abilities\":[\"netherGate\"],\"leaders\":[]}"));
        assertEquals(List.of(), PackFixture.apply(sources, io.github.noncontextual.playerecho.boss.FactionTemplateLoader.reservedAliases()));
        assertTrue(FactionPanel.rows(UUID.randomUUID(), 3, false, true).stream().anyMatch(t -> t.army().equals("harbor:crew")));
        assertTrue(FactionPanel.rows(UUID.randomUUID(), 3, false, false).stream().noneMatch(t -> "harbor:crew".equals(t.army())));
        // 卸包后消失
        PackFixture.clear();
        assertTrue(refs(HomeCatalogs.Kind.SQUADS, 0).stream().noneMatch(r -> r.startsWith("harbor:")));
        assertTrue(refs(HomeCatalogs.Kind.TRAITS, 0).stream().noneMatch(r -> r.startsWith("harbor:")));
    }

    @Test void entryCatalogsUseTheSharedFilterSet() {
        for (var k : List.of(HomeCatalogs.Kind.SKINS, HomeCatalogs.Kind.NAMES, HomeCatalogs.Kind.TRAITS))
            assertEquals(List.of("all", "person", "troop", "mctiers", "pack", "custom", "used"), HomeCatalogs.filters(k), k.name());
        assertEquals(List.of("all", "preset", "pack"), HomeCatalogs.filters(HomeCatalogs.Kind.SQUADS));
        assertTrue(HomeCatalogs.rows(HomeCatalogs.Kind.SKINS, null, 0).stream().anyMatch(r -> r.key().id().equals("preset:vanilla")));
    }

    private static List<String> refs(HomeCatalogs.Kind k, int filter) {
        return HomeCatalogs.rows(k, null, filter).stream().map(r -> r.key().id()).toList();
    }

    // ---------------- 维持在场 ----------------

    private static LeaderArmy reload() {
        JsonObject root = new JsonObject();
        LeaderArmy.store(root);
        LeaderArmy.clearAll();
        LeaderArmyFile.load(JsonParser.parseString(root.toString()).getAsJsonObject());
        return LeaderArmy.nul();
    }

    @Test void maintainEditPersistsAndRecomputesStaged() {
        LeaderArmy army = LeaderArmy.nul();
        var rows = HumanMaintain.rows(army);
        assertFalse(rows.isEmpty(), "NULL 有自动化用的编制");
        for (var r : rows) {
            assertEquals(r.preset() > 0 ? Integer.valueOf(r.preset()) : null, r.field(), "没设过：沿用编制 " + r.id());
            assertEquals(r.field() == null ? 0 : (int) Math.ceil(1.5 * r.field()) - r.field(), r.staged(), r.id());
        }
        String first = rows.getFirst().id();
        HumanMaintain.set(army, first, 10);
        var back = reload();
        assertEquals(Integer.valueOf(10), back.maintain.get(first), "落盘");
        var after = HumanMaintain.rows(back);
        assertEquals(Integer.valueOf(10), after.getFirst().field());
        assertEquals(5, after.getFirst().staged(), "⌈1.5 × 10⌉ − 10");
        for (int i = 1; i < rows.size(); i++) assertEquals(rows.get(i).field(), after.get(i).field(), "第一次改时其余行按编制填好");
        HumanMaintain.set(back, first, -3);
        assertEquals(Integer.valueOf(0), back.maintain.get(first), "下限 0");
        assertEquals(0, HumanMaintain.rows(back).getFirst().staged());
        HumanMaintain.apply(back);
        assertEquals(rows.getFirst().preset(), (int) back.maintain.get(first), "套用 = 写回编制的维持在场数");
    }

    @Test void runningHumanArmyTakesTheNewTable() {
        var config = new GateSkills.Config(java.util.Set.of(GateSkills.Skill.REFILL), GateSkills.Deploy.SURGE, 6);
        var model = GateSkills.Army.human(config, Map.of("a", 4), 0);
        assertEquals(4, model.maintain("a"));
        model.maintain(Map.of("a", 7, "b", 2));
        assertEquals(7, model.maintain("a"));
        assertEquals(2, model.maintain("b"));
        assertFalse(model.finite());
        assertEquals(4, HumanMaintain.staged(7), "⌈10.5⌉ − 7");
    }
}
