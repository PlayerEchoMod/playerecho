package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.KitEras;
import io.github.noncontextual.playerecho.kits.KitFill;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.Kits;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AC-KIT-3 的单元部分：faction_kits.json 的结构（design/faction_kits.md）。物品字符串能不能解析要原版注册表，在 GameTest ac_kit_3_faction_kits 里查；
 * 这里查格子名、字段、类别 / 阵营、kit 只含物品（不带熟练度 / 偏好 / 行为参数）、不改已有 kit。
 */
class FactionKitsDataTest {
    private static final Pattern SLOT = Pattern.compile("hotbar\\.[0-8]|inventory\\.([0-9]|1[0-9]|2[0-6])|armor\\.(head|chest|legs|feet)|weapon\\.offhand|enderchest\\.([0-9]|1[0-9]|2[0-6])");
    private static final Pattern ITEM = Pattern.compile("minecraft:[a-z_]+(\\[.*])?");
    private static final Set<String> KIT_KEYS = Set.of("name", "category", "faction", "note", "period", "head", "icon", "rows", "rowsFrom", "trimMaterial");
    private static final Set<String> CATEGORIES = Set.of("leader", "troop", "freak", "tier");

    private static JsonObject root() throws Exception {
        return data("/fakesoldiers/faction_kits.json");
    }

    private static JsonObject data(String resource) throws Exception {
        try (var in = FactionKitsDataTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, resource);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static JsonArray rows(JsonObject kits, JsonObject kit) {
        if (!kit.has("rowsFrom")) return kit.getAsJsonArray("rows");
        assertFalse(kit.has("rows"), "rowsFrom must not shadow local rows");
        JsonObject source = kits.getAsJsonObject(kit.get("rowsFrom").getAsString());
        assertNotNull(source, "missing rowsFrom source");
        assertTrue(source.has("rows") && !source.has("rowsFrom"), "rowsFrom must point directly to an equipment source");
        return source.getAsJsonArray("rows");
    }

    private static int depth(String s, char open, char close) {
        int d = 0;
        boolean quoted = false;
        for (char c : s.toCharArray()) {
            if (c == '"') quoted = !quoted;
            if (quoted) continue;
            if (c == open) d++;
            if (c == close && --d < 0) return -1;
        }
        return d;
    }

    @Test
    void ac_kit_3_structure() throws Exception {
        JsonObject root = root();
        List<String> order = root.getAsJsonArray("factionOrder").asList().stream().map(JsonElement::getAsString).toList();
        JsonObject kits = root.getAsJsonObject("kits");
        assertTrue(kits.size() >= 30, "expected 30 faction kits (AC-KIT-3; 10-31 AC-KIT-6 adds 7 person kits), got " + kits.size());
        for (var e : kits.entrySet()) {
            String id = e.getKey();
            JsonObject k = e.getValue().getAsJsonObject();
            for (String key : k.keySet()) assertTrue(KIT_KEYS.contains(key), id + ": kit carries a non-item field '" + key + "'");
            assertTrue(CATEGORIES.contains(k.get("category").getAsString()), id + ": category " + k.get("category"));
            assertTrue(order.contains(k.get("faction").getAsString()), id + ": faction " + k.get("faction") + " not in factionOrder");
            assertTrue(k.has("head") != k.has("icon"), id + ": needs exactly one of head / icon");
            if (k.has("icon")) assertTrue(ITEM.matcher(k.get("icon").getAsString()).matches(), id + ": icon " + k.get("icon"));
            Set<String> slots = new HashSet<>();
            if (Kits.isTokenOnlyKit(id)) {
                assertFalse(k.has("rows") || k.has("rowsFrom"), id + ": issued exclusively as a faction token");
                continue;
            }
            JsonArray equipment = rows(kits, k);
            if (equipment == null) continue;
            for (JsonElement r : equipment) {
                var row = r.getAsJsonArray();
                assertEquals(3, row.size(), id + ": row " + row);
                String slot = row.get(0).getAsString(), item = row.get(1).getAsString();
                int count = row.get(2).getAsInt();
                assertTrue(SLOT.matcher(slot).matches(), id + ": slot " + slot);
                assertTrue(slots.add(slot), id + ": slot " + slot + " used twice");
                assertTrue(ITEM.matcher(item).matches(), id + ": item " + item);
                assertEquals(0, depth(item, '[', ']'), id + ": unbalanced [] in " + item);
                assertEquals(0, depth(item, '{', '}'), id + ": unbalanced {} in " + item);
                assertTrue(count >= 1 && count <= 64, id + ": count " + count);
            }
            assertFalse(slots.isEmpty(), id + ": no items");
        }
    }

    /** AG1128 R12 (c) */
    @Test
    void builtinKitContentsHaveOneSourcePerSection() throws Exception {
        Map<String, String> items = new HashMap<>(), ender = new HashMap<>();
        JsonObject baked = data("/fakesoldiers/boss_kits.json");
        assertTrue(baked.keySet().containsAll(Set.of("null:SpokeIsHere", "null:JamatoP", "law:LettuceK", "nether:ClownPierce")));
        for (var entry : baked.entrySet()) {
            JsonObject kit = entry.getValue().getAsJsonObject();
            if (kit.has("items")) claim(items, entry.getKey(), "boss_kits.json");
            if (kit.has("ender")) claim(ender, entry.getKey(), "boss_kits.json");
        }
        for (String id : data(KitEras.RESOURCE).getAsJsonObject("eras").keySet()) {
            claim(items, id, "kit_eras.json");
            claim(ender, id, "kit_eras.json");
        }
        for (String id : data("/fakesoldiers/kit_null.json").getAsJsonObject("kits").keySet())
            claim(items, id, "kit_null.json");
        for (var entry : data("/fakesoldiers/lawfight_characters.json").entrySet())
            claimRows(items, ender, KitIds.PERSON + entry.getKey(), "lawfight_characters.json", entry.getValue().getAsJsonArray());

        JsonObject kits = root().getAsJsonObject("kits");
        for (var entry : kits.entrySet()) {
            String id = entry.getKey();
            JsonArray equipment = rows(kits, entry.getValue().getAsJsonObject());
            if (equipment != null) claimRows(items, ender, id, "faction_kits.json", equipment);
            if (!Kits.isTokenOnlyKit(id)) assertTrue(items.containsKey(id), id + " has no inventory source");
        }
    }

    private static void claimRows(Map<String, String> items, Map<String, String> ender, String id, String source, JsonArray rows) {
        boolean hasItems = false, hasEnder = false;
        for (JsonElement row : rows) {
            if (row.getAsJsonArray().get(0).getAsString().startsWith("enderchest.")) hasEnder = true;
            else hasItems = true;
        }
        if (hasItems) claim(items, id, source);
        if (hasEnder) claim(ender, id, source);
    }

    private static void claim(Map<String, String> sections, String id, String source) {
        String prior = sections.putIfAbsent(id, source);
        assertTrue(prior == null, id + " has content in both " + prior + " and " + source);
    }

    @Test
    void ac_kit_3_existingKitsUntouched() throws Exception {
        JsonObject root = root();
        // 已有 kit 的内容一律不改：势力 kit 的 id 不与已有内置 kit 重名，labels 只给已有 kit 打类别 / 阵营
        Set<String> existing = Set.of("null:SpokeIsHere", "null:soldier", "null:general", "null:commander", "person:_slicee");
        for (String id : root.getAsJsonObject("kits").keySet()) {
            assertFalse(existing.contains(id) || Kits.characterName(id) != null, id + " overrides an existing kit");
        }
        for (var e : root.getAsJsonObject("labels").entrySet()) {
            JsonObject l = e.getValue().getAsJsonObject();
            // period = 同名 kit 在列表 / 领取回复里的「xxx 时期」（AC-KIT-15）
            assertTrue(Set.of("category", "faction", "note", "period", "auxiliarySquad").containsAll(l.keySet()) && l.keySet().containsAll(Set.of("category", "faction")), e.getKey() + ": label fields " + l.keySet());
            if (l.has("auxiliarySquad")) {
                assertTrue(KitEras.families().containsKey(e.getKey()), e.getKey() + ": squad belongs on an imported family");
                assertTrue(l.getAsJsonPrimitive("auxiliarySquad").isNumber(), e.getKey() + ": squad number");
            }
            assertTrue(CATEGORIES.contains(l.get("category").getAsString()), e.getKey() + ": category");
            // AC-KIT-6：阵营按人物剧情里最新的归属，不再有"未标"
            assertFalse("未标".equals(l.get("faction").getAsString()), e.getKey() + ": still labelled 未标");
        }
    }

    /** AC-KIT-9 的单元部分：内置 kit 数据里不再有 max_stack_size（数量与原版上限的比较要注册表，在 GameTest ac_kit_9_vanilla_stacks） */
    @Test
    void ac_kit_9_noMaxStackSize() throws Exception {
        for (String f : List.of("faction_kits.json", "lawfight_characters.json", "kit_null.json")) {
            try (var in = FactionKitsDataTest.class.getResourceAsStream("/fakesoldiers/" + f)) {
                assertNotNull(in, f + " missing");
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertFalse(text.contains("max_stack_size"), f + " still raises a stack limit with max_stack_size");
            }
        }
    }

    /** AC-KIT-10：Cindercrest / Nether Kingdom 兵种与领袖的补给加量，LAW 兵种保持 wiki 的 5 / 16（design/faction_kits.md §2、§4，AI 助手代定 10-31） */
    @Test
    void ac_kit_10_supplies() throws Exception {
        JsonObject kits = root().getAsJsonObject("kits");
        // LAW 兵种 11-29 起照 VexBot 参考文件逐格抄（作者 11-28，kit_eras.md §1.5），不再按 wiki 的 5 / 16
        for (String id : List.of("cinder:soldier", "cinder:captain", "cinder:Saparata", "nether:entry"))
            assertSupplies(kits, id, 16, 32);   // nether:ClownPierce 定格在 boss_kits.json（AG1128 R6.4）
    }

    /** 金苹果总数恰好 apples；面包不在填充里补就恰好 bread，补了是 bread + 若干整组 64（AC-KIT-11） */
    private static void assertSupplies(JsonObject kits, String id, int apples, int bread) {
        int a = 0, b = 0;
        for (JsonElement r : kits.getAsJsonObject(id).getAsJsonArray("rows")) {
            var row = r.getAsJsonArray();
            if (row.get(1).getAsString().equals("minecraft:golden_apple")) a += row.get(2).getAsInt();
            if (row.get(1).getAsString().equals("minecraft:bread")) b += row.get(2).getAsInt();
        }
        assertEquals(apples, a, id + ": golden apples");
        assertTrue(b >= bread && (b - bread) % 64 == 0, id + ": bread " + b + ", expected " + bread + " plus whole stacks");
    }

    /**
     * AC-KIT-10：势力 kit 背包至少塞满四分之三（作者 10-31）：主区 36 格里占用 ≥ 27（含发放时加在第一个空背包格的末影箱）；
     * 填充方块：Nether Kingdom 与 JamatoP 时期首领下界岩（作者 10-31），NULL 末地石，其余圆石
     */
    @Test
    void ac_kit_10_threeQuartersFull() throws Exception {
        JsonObject kits = root().getAsJsonObject("kits");
        Set<String> baked = data("/fakesoldiers/boss_kits.json").keySet();
        for (var e : kits.entrySet()) {
            // MCTiers 标准 kit 豁免：照标准原样，本来就空（作者 11-05，docs/design/pvp_skills_0806.md §2）
            if (e.getKey().startsWith("tier:")) continue;
            // 作者 11-25 定格的 kit（boss_kits.json）按烘焙内容发，不在这里查（AG1128 R6.4）
            if (baked.contains(e.getKey())) continue;
            if (Kits.isTokenOnlyKit(e.getKey())) continue;
            // LAW 兵种照 VexBot 参考文件原样（作者 11-28，kit_eras.md §1.5）：杂兵、士兵、精锐本来就只有十来件
            if (Set.of("law:grunt", "law:lawman", "law:elite").contains(e.getKey())) continue;
            JsonObject k = e.getValue().getAsJsonObject();
            Set<Integer> used = new HashSet<>();
            Set<String> blocks = new HashSet<>();
            for (JsonElement r : rows(kits, k)) {
                String slot = r.getAsJsonArray().get(0).getAsString(), item = r.getAsJsonArray().get(1).getAsString();
                if (slot.startsWith("hotbar.")) used.add(Integer.parseInt(slot.substring(7)));
                if (slot.startsWith("inventory.")) used.add(9 + Integer.parseInt(slot.substring(10)));
                if (Set.of("minecraft:cobblestone", "minecraft:end_stone", "minecraft:netherrack").contains(item)) blocks.add(item);
            }
            boolean enderRoom = used.stream().filter(i -> i >= 9).count() < 27;
            int issued = used.size() + (enderRoom ? 1 : 0);
            assertTrue(issued >= 27, e.getKey() + ": only " + issued + " main slots used");
            String faction = k.get("faction").getAsString();
            String want = faction.equals("nether") ? "minecraft:netherrack"
                    : faction.equals("null") ? "minecraft:end_stone" : "minecraft:cobblestone";
            for (String b : blocks) assertEquals(want, b, e.getKey() + ": filler block");
        }
    }
    /**
     * AC-KIT-13 的单元部分（TODO 4z3c）：JSON 里登记的每套内置 kit 都有一行注，注不带方块名括号（作者 10-31「不用带括号里面的东西」）；
     * 领袖与陌生人与怪胎两类的势力 kit 显示名只写昵称（不带「（」「 · 」）
     */
    @Test
    void ac_kit_13_notesAndNicknames() throws Exception {
        JsonObject root = root();
        for (String section : List.of("kits", "labels")) {
            for (var e : root.getAsJsonObject(section).entrySet()) {
                JsonObject k = e.getValue().getAsJsonObject();
                // 作者 11-20：note 只留职务说明（可以没有），时期一律在 period；两样都不写方块名，note 里不再写时期
                if (k.has("note")) {
                    String note = k.get("note").getAsString();
                    assertFalse(note.isBlank() || note.contains("末地石") || note.contains("下界岩") || note.endsWith("时期"), e.getKey() + ": note " + note);
                }
                if (k.has("period")) assertFalse(k.get("period").getAsString().isBlank(), e.getKey() + ": blank period");
                // 每套人物 / 领袖 / 兵种 kit 都有时期或职务说明之一（MCTiers 标准 kit 有 note）
                var era = KitEras.era(e.getKey());
                assertTrue(k.has("note") || k.has("period") || era != null && !era.period().isBlank(), e.getKey() + ": neither note nor period");
                assertFalse("LAW（盟友）".equals(k.get("faction").getAsString()), e.getKey() + ": the LAW（盟友） faction value is gone (owner 11-20)");
                // MCTiers 标准 kit 显示名是「MCTiers · 重锤」这种（作者 11-05），不是人物昵称
                if (k.has("name") && !Set.of("troop", "tier").contains(k.get("category").getAsString())) {
                    String name = k.get("name").getAsString();
                    assertFalse(name.contains("（") || name.contains(" · "), e.getKey() + ": display name is not a bare nickname: " + name);
                }
            }
        }
        assertEquals("LAW 首领（King of LAW）", root.getAsJsonObject("kits").getAsJsonObject("law:LettuceK").get("note").getAsString());
        assertEquals("LettuceK", root.getAsJsonObject("kits").getAsJsonObject("law:LettuceK").get("name").getAsString());
        assertEquals("Cindercrest 小队长（被迫加入，原 LAW）", root.getAsJsonObject("labels").getAsJsonObject("person:LettuceK").get("note").getAsString());
        assertEquals("NULL 首领", root.getAsJsonObject("kits").getAsJsonObject("null:JamatoP").get("note").getAsString());
        assertEquals("Null 首领时期", root.getAsJsonObject("kits").getAsJsonObject("null:JamatoP").get("period").getAsString());
        assertEquals("被 Spoke 击败时期", root.getAsJsonObject("kits").getAsJsonObject("person:JamatoP").get("period").getAsString());
        assertEquals("Cindercrest 小队长时期", root.getAsJsonObject("labels").getAsJsonObject("person:LettuceK").get("period").getAsString());
    }

    /** AC-KIT-14 的单元部分：Wraith 按 wiki 现行（翡翠肋骨纹饰）套，护甲 / 鞘翅 / 重锤 / 三叉戟带消失诅咒，图腾不堆叠 */
    @Test
    void ac_kit_14_wraith() throws Exception {
        JsonObject k = root().getAsJsonObject("kits").getAsJsonObject("null:wraith");
        assertNotNull(k, "null:wraith missing");
        assertEquals("troop", k.get("category").getAsString());
        assertEquals("null", k.get("faction").getAsString());
        assertEquals("Wraith（鞘翅三叉戟锤）", k.get("name").getAsString());
        assertEquals("SpokeIsHere 时期", k.get("period").getAsString());
        int vanishing = 0, totems = 0;
        for (JsonElement r : k.getAsJsonArray("rows")) {
            String item = r.getAsJsonArray().get(1).getAsString();
            if (item.contains("vanishing_curse:1")) vanishing++;
            if (item.startsWith("minecraft:totem_of_undying")) assertEquals(1, r.getAsJsonArray().get(2).getAsInt(), "stacked totem");
            if (item.startsWith("minecraft:totem_of_undying")) totems++;
            if (item.startsWith("minecraft:netherite_") && item.contains("minecraft:trim=")) assertTrue(item.contains("material:\"minecraft:emerald\"") && item.contains("minecraft:rib"), item);
        }
        assertEquals(7, vanishing, "4 armour + elytra + mace + trident carry Curse of Vanishing");
        assertEquals(1, totems);
        JsonObject pre = root().getAsJsonObject("kits").getAsJsonObject(KitFill.WRAITH_PRE_NULL);
        assertNotNull(pre);
        assertEquals("Wraith（鞘翅三叉戟锤）", pre.get("name").getAsString());
        assertEquals("NULL 之前", pre.get("period").getAsString());
        assertEquals(KitFill.WRAITH, pre.get("rowsFrom").getAsString());
        assertEquals("minecraft:diamond", pre.get("trimMaterial").getAsString());
    }
}
