package io.github.noncontextual.playerecho.kits;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** 内置 kit 一套一个文件（KITFMT1219）：目录和文件对得上，内容守住每套都要守的几条 */
class BuiltinKitsTest {
    private static final Path DIR = Path.of("common/src/main/resources/fakesoldiers/kits");
    private static final String BLOCKS = "minecraft:(.*_ice|.*_block|end_stone|netherrack|obsidian|cobblestone|stone|.*_planks|deepslate|cobbled_deepslate|.*_log|.*_wood|dirt|.*_concrete|.*_wool|.*_terracotta|.*sandstone|.*_bricks?)";

    private static JsonObject index() throws Exception {
        return JsonParser.parseString(Files.readString(DIR.resolve("index.json"))).getAsJsonObject();
    }

    @Test void indexAndFilesMatch() throws Exception {
        Set<String> listed = new TreeSet<>(), files = new TreeSet<>();
        for (String id : index().keySet()) listed.add(id.replace(':', '/') + ".json");
        try (var all = Files.walk(DIR)) {
            all.filter(Files::isRegularFile).map(f -> DIR.relativize(f).toString().replace('\\', '/')).filter(f -> !f.equals("index.json")).forEach(files::add);
        }
        assertEquals(listed, files);
        for (String id : KitFiles.ids())
            assertEquals(KitIssue.isTokenOnlyKit(id), KitFiles.items(id).isEmpty(), id + "：只有靠信物的首领 kit 可以是空的");
    }

    @Test void labelsAreComplete() throws Exception {
        for (String id : KitFiles.ids()) {
            var row = BuiltinKits.row(id);
            assertTrue(Set.of("leader", "troop", "freak", "tier").contains(row.category()), id + " category " + row.category());
            assertNotEquals("未标", row.faction(), id);
            assertTrue(row.note() != null || row.def().era() != null, id + "：职务和时期至少写一个");
            assertTrue(row.note() == null || !row.note().isBlank() && !row.note().endsWith("时期"), id + " note " + row.note());
            assertTrue(row.person() != null ^ (row.category().equals("troop") || row.category().equals("tier")), id + " person " + row.person());
            assertTrue(row.base() == null || BuiltinKits.row(row.base()) != null, id + " base " + row.base());
            if (row.person() != null && !Kits.imported(id))
                assertFalse(row.def().name().contains("（") || row.def().name().contains(" · "), id + " name " + row.def().name());
        }
    }

    @Test void contentsKeepTheCommonRules() throws Exception {
        JsonObject index = index();
        List<String> bad = new java.util.ArrayList<>();
        for (String id : KitFiles.ids()) {
            var main = KitFiles.main(id);
            var all = new java.util.ArrayList<>(KitFiles.items(id));
            all.addAll(KitFiles.ender(id));
            if (main.size() > 36 - Snapshot.InventoryView.RESERVE && !index.getAsJsonObject(id).has("full")) bad.add(id + "：主包没留空格");
            for (var r : all) {
                if (r.is("potion") && r.potion() != null && !r.potion().equals("minecraft:water")) bad.add(id + "：带了饮用药水 " + r.potion());
                if (r.components().has("minecraft:max_stack_size")) bad.add(id + "：改了堆叠上限");
                for (String book : List.of("written_book_content", "writable_book_content"))
                    if (r.component(book) != null && r.component(book).getAsJsonArray("pages") != null && !r.component(book).getAsJsonArray("pages").isEmpty()) bad.add(id + "：书里有字");
            }
            if (Kits.isTier(id) || KitIssue.isTokenOnlyKit(id) || index.getAsJsonObject(id).has("full")) continue;
            if (main.stream().noneMatch(r -> r.id() != null && r.id().matches(BLOCKS))) bad.add(id + "：没有搭路方块");
        }
        assertEquals(List.of(), bad);
    }

    @Test void everyWraithCarriesThreeLongInvisibilityInMain() {
        for (String id : KitFiles.ids()) if (id.startsWith("troop:null_wraith"))
            assertTrue(KitFiles.main(id).stream().filter(r -> r.is("splash_potion") && "minecraft:long_invisibility".equals(r.potion())).count() >= 3, id);
    }

    @Test void auxiliaryFamiliesAreNeutralPeople() {
        var squads = Kits.auxiliarySquads();
        assertEquals(36, squads.size());
        squads.forEach((id, no) -> {
            var label = Kits.builtinLabel(id);
            assertEquals(Kits.Category.FREAK, label.category(), id);
            assertEquals("无", label.faction(), id);
            assertTrue(Auxiliaries.choices().stream().anyMatch(s -> s.name().equalsIgnoreCase(KitIcons.person(id))), id);
            assertEquals(no.intValue(), Squad.auxiliaryPool(KitIcons.person(id)), id);
        });
    }

    @Test void factionRostersReferenceKnownKits() {
        Set<String> leaders = new HashSet<>();
        for (String faction : ContentRegistry.get().factionIds()) for (String id : EquipmentFixtures.eraIds(faction)) {
            var era = TroopFixture.era(faction, id);
            for (String kit : TroopFixture.rosterOf(era).values()) {
                assertNotNull(BuiltinKits.row(kit), kit);
                assertFalse(Kits.imported(kit) || kit.endsWith(".pre_null"), kit);
                assertEquals(Kits.Category.TROOP, Kits.builtinLabel(kit).category(), kit);
            }
            for (String kit : era.leaderKits()) {
                assertTrue(leaders.add(kit), kit);
                assertEquals(Kits.Category.LEADER, Kits.builtinLabel(kit).category(), kit);
            }
            for (String kit : TroopFixture.personKits(era)) assertNotNull(BuiltinKits.row(kit), kit);
        }
    }
}
