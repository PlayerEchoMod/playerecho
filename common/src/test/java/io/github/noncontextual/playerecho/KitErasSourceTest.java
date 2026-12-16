package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitEras;
import io.github.noncontextual.playerecho.kits.KitFill;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.Kits;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.world.item.component.WrittenBookContent;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 导入时期的一个来源（design/kit_eras.md §4.3，C4）：kit_eras.json 只由 tools/vexbot/import.py 生成，键只能是 person:*，
 * 不与手写 / 定格 kit 重键；KitFill 按键写死的表与 enderSupply 不含导入时期；boss_kits.json 不动；生成文件与输入一致、没有屏蔽词。
 * 正式文件（B3 首次导入前不存在）与测试样本 kit_eras_sample.json 都查
 */
class KitErasSourceTest {
    private static final Path TOOLS = Path.of("tools", "vexbot");

    private static String text(String resource) throws Exception {
        try (var in = KitErasSourceTest.class.getResourceAsStream(resource)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    private static JsonObject json(String resource) throws Exception {
        String t = text(resource);
        return t == null ? null : JsonParser.parseString(t).getAsJsonObject();
    }

    private static String sha(String s) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    private static String tool(Path p) throws Exception {
        return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 结构：键是 person:*、属于登记的家族，家族 order 第一个是默认、列出它的每个时期 */
    private static void shape(String name, JsonObject root) {
        JsonObject families = root.getAsJsonObject("families"), eras = root.getAsJsonObject("eras");
        Set<String> listed = new HashSet<>();
        for (var f : families.entrySet()) {
            assertTrue(f.getKey().startsWith(KitIds.PERSON), name + " family " + f.getKey());
            var order = f.getValue().getAsJsonObject().getAsJsonArray("order");
            assertEquals(f.getKey(), f.getValue().getAsJsonObject().get("default").getAsString(), name + " default key = family key");
            assertEquals(f.getKey(), order.get(0).getAsString(), name + " " + f.getKey() + " order starts with the default");
            for (JsonElement k : order) assertTrue(listed.add(k.getAsString()), name + " listed twice: " + k);
        }
        for (var e : eras.entrySet()) {
            String fam = e.getValue().getAsJsonObject().get("family").getAsString();
            assertTrue(e.getKey().equals(fam) || e.getKey().startsWith(fam + "."), name + " " + e.getKey() + " not in family " + fam);
            assertTrue(families.has(fam) && listed.contains(e.getKey()), name + " " + e.getKey() + " missing from its family order");
            assertEquals(41, e.getValue().getAsJsonObject().getAsJsonArray("items").size(), name + " " + e.getKey());
            assertEquals(27, e.getValue().getAsJsonObject().getAsJsonArray("ender").size(), name + " " + e.getKey());
        }
    }

    /** 生成文件与输入一致：manifestSha = 清单 + 词表 + 标记表 + 屏蔽词的摘要（同 import.py） */
    private static void inputs(String name, JsonObject root, Path manifest) throws Exception {
        if (!Files.exists(manifest)) return;
        String all = tool(manifest) + tool(TOOLS.resolve("labels.json")) + tool(TOOLS.resolve("markers.json")) + tool(TOOLS.resolve("blocklist.txt"));
        assertEquals(sha(all), root.getAsJsonObject("generated").get("manifestSha").getAsString(),
                name + " is stale or hand-edited: rerun python -I tools/vexbot/import.py");
    }

    private static void noBlockedWords(String name, String text) throws Exception {
        Path list = TOOLS.resolve("blocklist.txt");
        if (!Files.exists(list)) return;
        List<String> alts = new ArrayList<>();
        for (String l : Files.readAllLines(list, StandardCharsets.UTF_8))
            if (!l.isBlank() && !l.startsWith("#")) alts.add(new String(Base64.getDecoder().decode(l.trim()), StandardCharsets.UTF_8));
        assertFalse(Pattern.compile(String.join("|", alts), Pattern.CASE_INSENSITIVE).matcher(text.replaceAll("§.", "")).find(),
                name + " carries a blocked word");
    }

    @Test
    void sampleHasTheGeneratedShapeAndMatchesItsInputs() throws Exception {
        JsonObject sample = json("/fakesoldiers/kit_eras_sample.json");
        assertNotNull(sample, "kit_eras_sample.json");
        shape("sample", sample);
        inputs("sample", sample, TOOLS.resolve("fixtures").resolve("manifest.json"));
        noBlockedWords("sample", text("/fakesoldiers/kit_eras_sample.json"));
    }

    @Test
    void importedErasInheritFamilyTagsAndNewFamiliesCanBeRecruited() throws Exception {
        JsonObject fk = json("/fakesoldiers/faction_kits.json");
        Set<String> configured = new HashSet<>(fk.getAsJsonObject("kits").keySet());
        configured.addAll(fk.getAsJsonObject("labels").keySet());
        Set<String> auxiliaries = new HashSet<>(Auxiliaries.choices().stream().map(UnitSpec::kit).toList());
        Set<String> newFamilies = new HashSet<>();
        for (var era : KitEras.eras().values()) {
            Kits.Label label = Kits.builtinLabel(era.key());
            if (!configured.contains(era.key())) {
                Kits.Label family = Kits.builtinLabel(era.family());
                assertEquals(family.category(), label.category(), era.key());
                assertEquals(family.faction(), label.faction(), era.key());
            }
            if (Kits.auxiliarySquads().containsKey(era.family())) {
                assertEquals(Kits.Category.FREAK, label.category(), era.key());
                assertEquals("无", label.faction(), era.key());
                assertTrue(Auxiliaries.choices().stream().anyMatch(s -> s.name().equalsIgnoreCase(Kits.person(era.key()))), era.key());
                assertEquals(Kits.auxiliarySquads().get(era.family()).intValue(), Squad.auxiliaryPool(Kits.person(era.key())), era.key());
                newFamilies.add(era.family());
            } else if (!configured.contains(era.key()) && !era.nonLeaderPeriod()) {
                assertFalse(auxiliaries.contains(era.key()), era.key());
            }
        }
        Set<String> activeFamilies = new HashSet<>(Kits.auxiliarySquads().keySet());
        assertEquals(activeFamilies, newFamilies);
        assertEquals(41, newFamilies.size());
    }

    @Test
    void importedErasHaveOneSource() throws Exception {
        JsonObject root = json(KitEras.RESOURCE);
        assertNotNull(root, "kit_eras.json is committed (B3 first import)");
        shape("kit_eras.json", root);
        inputs("kit_eras.json", root, TOOLS.resolve("manifest.json"));
        noBlockedWords("kit_eras.json", text(KitEras.RESOURCE));
        Set<String> hand = new HashSet<>();
        JsonObject fk = json("/fakesoldiers/faction_kits.json");
        for (var e : fk.getAsJsonObject("kits").entrySet())
            if (e.getValue().getAsJsonObject().has("rows") || e.getValue().getAsJsonObject().has("rowsFrom")) hand.add(e.getKey());
        for (String c : json("/fakesoldiers/lawfight_characters.json").keySet()) hand.add(KitIds.PERSON + c);
        Path manifest = TOOLS.resolve("manifest.json");
        if (Files.exists(manifest)) {
            JsonObject persons = JsonParser.parseString(tool(manifest)).getAsJsonObject().getAsJsonObject("persons");
            for (var entry : persons.entrySet()) {
                JsonElement source = entry.getValue().getAsJsonObject().get("default");
                if (source == null || !"hand".equals(source.getAsString())) continue;
                String id = entry.getKey();
                assertTrue(hand.contains(id), id + " has no hand-written rows");
                assertEquals(id, KitEras.families().get(id).defaultKey());
                assertNull(KitEras.era(id), id + " must keep its imported items under a separate era key");
                assertTrue(KitEras.families().get(id).order().stream().anyMatch(KitEras::has), id + " has no imported era");
            }
        }
        Set<String> tables = new HashSet<>();
        for (JsonElement rule : fk.getAsJsonObject("fill").getAsJsonArray("rules"))
            if (rule.getAsJsonObject().has("match")) for (JsonElement m : rule.getAsJsonObject().getAsJsonArray("match"))
                if (!m.getAsString().endsWith("*")) tables.add(m.getAsString());
        tables.addAll(fk.getAsJsonObject("enderSupply").keySet());
        for (String k : root.getAsJsonObject("eras").keySet()) {
            assertNull(Kits.characterName(k), k + " resolves to hand-written character rows");
            assertFalse(tables.contains(k), k + " still in a KitFill key table or enderSupply");
        }
    }

    @Test
    void importedErasHaveNoBookPagesOrAuthors() throws Exception {
        JsonObject root = json(KitEras.RESOURCE);
        assertNotNull(root, "kit_eras.json");
        for (var era : root.getAsJsonObject("eras").entrySet()) {
            noBookPages(era.getValue(), era.getKey());
        }
    }

    private static void noBookPages(JsonElement node, String era) {
        if (node.isJsonArray()) {
            for (JsonElement element : node.getAsJsonArray()) noBookPages(element, era);
        } else if (node.isJsonObject()) {
            for (var entry : node.getAsJsonObject().entrySet()) {
                String component = entry.getKey();
                if (component.equals("minecraft:written_book_content") || component.equals("minecraft:writable_book_content")) {
                    var book = entry.getValue().getAsJsonObject();
                    var pages = book.getAsJsonArray("pages");
                    assertTrue(pages != null && pages.isEmpty(), era + " " + component);
                    if (component.equals("minecraft:written_book_content")) {
                        assertEquals("", book.get("author").getAsString(), era);
                        assertTrue(WrittenBookContent.CODEC.parse(JsonOps.INSTANCE, book).isSuccess(),
                                era + " written book must still decode");
                    }
                } else {
                    noBookPages(entry.getValue(), era);
                }
            }
        }
    }

    @Test
    void factionRostersReferenceHandWrittenUnitsAndKnownPeople() throws Exception {
        Set<String> hand = new HashSet<>(json("/fakesoldiers/kit_null.json").getAsJsonObject("kits").keySet());
        for (var entry : json("/fakesoldiers/faction_kits.json").getAsJsonObject("kits").entrySet()) {
            JsonObject kit = entry.getValue().getAsJsonObject();
            if (kit.has("rows") || kit.has("rowsFrom")) hand.add(entry.getKey());
        }
        Set<String> leaders = new HashSet<>();
        for (String faction : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds()) {
            for (String id : EquipmentFixtures.eraIds(faction)) {
                var era = FactionDefs.era(faction, id);
                for (var entry : era.roster().entrySet()) {
                    assertNotNull(NullArmy.Rank.byKey(faction, entry.getKey()), faction + "/" + id + "/" + entry.getKey());
                    assertTrue(hand.contains(entry.getValue()), entry.getValue());
                    assertFalse(entry.getValue().endsWith(".pre_null"), entry.getValue());
                    assertEquals(Kits.Category.TROOP, Kits.builtinLabel(entry.getValue()).category(), entry.getValue());
                }
                for (String kit : era.leaderKits()) {
                    assertTrue(leaders.add(kit), kit);
                    assertTrue(Kits.allBuiltinIds().contains(kit), kit);
                    assertEquals(Kits.Category.LEADER, Kits.builtinLabel(kit).category(), kit);
                }
                for (String kit : era.personKits()) assertTrue(Kits.allBuiltinIds().contains(kit), kit);
            }
        }
    }

    /** boss_kits.json 是作者定稿（§1.2 第 1 条「不动」）：摘要等于基线 */
    @Test
    void bossKitsStayAsTheOwnerFinalisedThem() throws Exception {
        assertEquals(text("/fakesoldiers/boss_kits.sha256").trim(), sha(text("/fakesoldiers/boss_kits.json")));
    }
}
