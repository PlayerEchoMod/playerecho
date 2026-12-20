package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitPacks;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KitPanelCatalogTest {
    @Test void summonPickersUseTheBotCatalog() throws Exception {
        Path ui = Path.of("common/src/main/java/io/github/noncontextual/playerecho/ui");
        String source = Files.readString(ui.resolve("StrikeCards.java"));
        String bots = Files.readString(ui.resolve("BotPanel.java"));
        assertTrue(bots.contains("PanelCatalog.rows(viewer, EntryStore.BOTS"));
        assertTrue(source.contains("BotPanel.pick(") && !source.contains("PresetCatalog.bots()"));
        assertFalse(source.contains("KitPanel.pick("));
        assertFalse(source.contains("KitPanelCatalog") || source.contains("Kits.list(")
                || source.contains("Kits.order(") || source.contains("KitFamilies.catalog()") || source.contains("KitEraPage"));
        assertTrue(Files.readString(ui.resolve("KitPanel.java")).contains("KitPanelCatalog.list(server, viewer.getUUID())"));
    }

    @Test void wraithCardsAreThreeRoleFamiliesWithTwoErasEach() {
        var wraith = KitPanelCatalog.ordered(List.of()).stream()
                .filter(entry -> entry.family().startsWith("troop:null_wraith")).toList();
        assertEquals(3, wraith.size());
        for (var entry : wraith) {
            assertNotEquals("Wraith", entry.name());
            assertEquals(2, entry.eras().size(), entry.name());
        }
    }

    /** ontology §2.1：首领 kit 按 XXX 折进人物家族，一个人一格 */
    @Test void leaderKitsFoldIntoTheirPersonFamily() {
        var entries = KitPanelCatalog.ordered(List.of());
        var families = KitFamilies.catalog();
        assertEquals(families.size(), entries.size());
        for (var entry : entries) assertEquals(families.get(entry.family()), entry.eras());
        var person = entries.stream().filter(e -> "person:JamatoP".equals(e.family())).findFirst().orElseThrow();
        assertTrue(person.eras().containsAll(List.of("person:JamatoP.null_leader", "person:JamatoP.defeated")), person.eras().toString());
        assertEquals("person", person.group());
        assertEquals("JamatoP", person.name());
        assertTrue(entries.stream().noneMatch(e -> "person:JamatoP.null_leader".equals(e.family())));
    }
    /** 同一个 XXX 的条目在任何目录里都挨着、同一个折叠键 */
    @Test void catalogsKeepOneFamilyTogether() {
        for (var table : List.of(io.github.noncontextual.playerecho.army.EntryStore.BOTS, io.github.noncontextual.playerecho.army.EntryStore.SKINS,
                io.github.noncontextual.playerecho.army.EntryStore.RULES)) {
            var seen = new java.util.LinkedHashSet<String>();
            String last = null;
            for (var e : io.github.noncontextual.playerecho.army.PresetCatalog.catalog(null, table)) {
                if (!e.family().equals(last)) assertTrue(seen.add(e.family()), e.key().id() + " is apart from its family");
                last = e.family();
            }
        }
        assertEquals("ns:hero.late", new io.github.noncontextual.playerecho.army.PresetCatalog.Entry("ns:hero.late", "x", "pack").family());
    }

    /** 面板上给玩家看的名字不是内部编号，同一张表里也不重名；面板代码不再把引用原样写进格子 */
    @Test void namesShownToPlayersAreNotReferences() throws java.io.IOException {
        for (var table : List.of(io.github.noncontextual.playerecho.army.EntryStore.BOTS, io.github.noncontextual.playerecho.army.EntryStore.STYLES,
                io.github.noncontextual.playerecho.army.EntryStore.PROFICIENCIES)) {
            var seen = new java.util.HashSet<String>();
            for (var e : io.github.noncontextual.playerecho.army.PresetCatalog.presets(table)) {
                assertTrue(!e.name().contains(":") && !e.name().contains("troop"), e.key().id() + " is shown as " + e.name());
                assertTrue(seen.add(e.name()), e.key().id() + " shares the name " + e.name());
            }
        }
        assertEquals("null_soldier.spoke", BotFields.plain("preset:troop:null_soldier.spoke"));
        assertEquals("自建 3", BotFields.plain("custom:3"));
        assertEquals("数据包 harbor:guard", BotFields.origin("harbor:guard"));
        assertEquals(null, BotFields.origin("preset:troop:law_grunt.lettuce"));
        assertThrows(IllegalArgumentException.class, () -> PanelLore.tr("edit.source", new io.github.noncontextual.playerecho.kits.Ref("preset:neutral")));
        var ui = java.nio.file.Path.of("common/src/main/java/io/github/noncontextual/playerecho/ui");
        try (var files = java.nio.file.Files.list(ui)) {
            for (var f : files.toList()) {
                String code = java.nio.file.Files.readString(f);
                for (String shown : List.of("Component.literal(ref), PanelCell", "\"引用：\""))
                    assertTrue(!code.contains(shown), f.getFileName() + " prints a reference: " + shown);
                var taken = java.util.regex.Pattern.compile("(literal|\\.name|\\.about|\\.mark)\\((\\w+\\.)*(key|\\w+Ref)\\(\\)\\.id\\(\\)").matcher(code);
                assertTrue(!taken.find(), () -> f.getFileName() + " prints a reference: " + taken.group());
            }
        }
    }

    /** 审计 #21：与内置同名的数据包 kit 单独一格，Bot 的 Kit 格回传各自的引用 */
    @Test void packKitWithABuiltinIdListsBesideTheBuiltin() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        String same = "mctiers:axe.standard";
        io.github.noncontextual.playerecho.kits.KitFixtures.publishPacks(java.util.Map.of(same,
                List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK))));
        try {
            var entries = KitPanelCatalog.ordered(List.of());
            var pack = entries.stream().filter(e -> e.card().isPack()).toList();
            assertEquals(1, pack.size());
            assertEquals(KitPacks.PACK + same, pack.getFirst().card().builtin());
            assertEquals(same, KitPanel.refOf(pack.getFirst().card()));
            var builtin = entries.stream().filter(e -> e.eras().contains(same)).findFirst().orElseThrow();
            assertFalse(builtin.card().isPack());
            assertEquals("preset:" + same, KitPanel.refOf(new Kits.Kit("x", List.of(), null, same, null, false)));
        } finally {
            io.github.noncontextual.playerecho.kits.KitFixtures.publishPacks(java.util.Map.of());
        }
    }

    /** 内置 kit 有大写（person:Wemmbu.kingdoms），同名数据包 kit 小写；陪练面板与命令解析一样按小写判重名，留住 preset: */
    @Test void sparCommandKeepsPresetWhenAPackKitDiffersOnlyInCase() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        String builtin = "person:Wemmbu.kingdoms", pack = "person:wemmbu.kingdoms";
        assertTrue(Kits.allBuiltinIds().contains(builtin));
        io.github.noncontextual.playerecho.kits.KitFixtures.publishPacks(java.util.Map.of(pack,
                List.of(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK))));
        try {
            String cmd = new SparPage.Draft("preset:" + builtin, 3).command();
            assertTrue(cmd.endsWith(" kit preset:" + builtin), cmd);
            var cards = List.of(new Kits.Kit("builtin", List.of(), null, builtin, null, false), new Kits.Kit(pack, List.of(), null, KitPacks.PACK + pack, null, false));
            assertEquals(0, Kits.resolve(cards, cmd.substring(cmd.indexOf(" kit ") + 5)).index(), "the command picks the built-in");
            assertTrue(new SparPage.Draft("preset:troop:null_soldier.spoke", 1).wins(3).command().contains(" tier 1 wins 3 kit "));
            assertEquals(3, io.github.noncontextual.playerecho.dev.PvpSpar.wins("player x wins 3 kit sword"));
            assertEquals(1, io.github.noncontextual.playerecho.dev.PvpSpar.wins("player x kit sword"));
            assertEquals(0, io.github.noncontextual.playerecho.dev.PvpSpar.wins("player x wins 99"));
            assertTrue(new SparPage.Draft("preset:troop:null_soldier.spoke", 3).command().endsWith(" kit troop:null_soldier.spoke"));
            assertEquals("playerecho dev spar player " + io.github.noncontextual.playerecho.army.Players.DEFAULT_BOT + " tier 0", new SparPage.Draft(null, 3).tier(-1).command(),
                    "the opponent is always a NULL soldier; tier clamps to 0..5");
        } finally {
            io.github.noncontextual.playerecho.kits.KitFixtures.publishPacks(java.util.Map.of());
        }
    }
}
