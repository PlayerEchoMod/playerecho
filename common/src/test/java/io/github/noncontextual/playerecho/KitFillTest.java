package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.kits.KitEras;
import io.github.noncontextual.playerecho.kits.KitFill;
import io.github.noncontextual.playerecho.kits.Kits;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 内置默认 kit 追加层（KitFill，design/faction_kits.md §8，AC-KIT-17）：用资源里的真实底稿（北方议会快照 / faction_kits rows）按物品 id 跑同一条流水线。
 * 堆叠上限按原版手写（工具 / 护甲 / 药水 / 图腾 / 盒 1，珍珠 16，其余 64）；附魔只当组件字符串比较，不进注册表
 */
class KitFillTest {
    /** 隐身行军每兵至少两瓶长效喷溅隐身（faction_kits.json fill，atLeast 2） */
    static final int STEALTH = 2;

    /** 一格：物品 id、数量、药水 id、组件（比较用） */
    record Tok(String item, int count, String potion, String comps) {
        static final Tok EMPTY = new Tok("minecraft:air", 0, null, "");
    }

    static final class Ops implements KitFill.Ops<Tok> {
        final List<String> logs = new ArrayList<>();

        @Override public Tok empty() { return Tok.EMPTY; }

        @Override public boolean isEmpty(Tok s) { return s.count() <= 0; }

        @Override public String item(Tok s) { return s.item(); }

        @Override public String potion(Tok s) { return s.potion(); }

        @Override public boolean same(Tok a, Tok b) { return a.item().equals(b.item()) && a.comps().equals(b.comps()); }

        @Override public int count(Tok s) { return s.count(); }

        @Override
        public int max(Tok s) {
            String i = s.item();
            if (i.equals("minecraft:ender_pearl")) return 16;
            if (i.matches(".*(_sword|_axe|_pickaxe|_spear|_helmet|_chestplate|_leggings|_boots|shulker_box|potion|totem_of_undying|elytra|shield|bucket|mace|bow|crossbow|trident|tnt_minecart|flint_and_steel)"))
                return 1;
            return 64;
        }

        @Override public Tok withCount(Tok s, int n) { return new Tok(s.item(), n, s.potion(), s.comps()); }

        @Override
        public Tok make(String key) {
            if (key.startsWith(KitFill.K_TIPPED)) {
                String p = key.substring(KitFill.K_TIPPED.length());
                return new Tok(KitFill.TIPPED, 1, p, "potion=" + p);
            }
            if (key.startsWith(KitFill.K_SPLASH)) {
                String p = key.substring(KitFill.K_SPLASH.length());
                return new Tok(KitFill.SPLASH, 1, p, "potion=" + p);
            }
            return switch (key) {
                case KitFill.K_BOX_LIME -> new Tok("minecraft:lime_shulker_box", 1, null, "");
                case KitFill.K_BOX_BLACK -> new Tok("minecraft:black_shulker_box", 1, null, "");
                // 与 faction_kits rows 里鞘翅烟花的组件字符串一致（生产按组件相等合堆）
                case KitFill.K_ROCKET -> new Tok("minecraft:firework_rocket", 1, null, "minecraft:fireworks={flight_duration:3}");
                case KitFill.K_BOW -> new Tok("minecraft:bow", 1, null, "flame");
                case KitFill.K_PICKAXE -> new Tok(KitFill.PICKAXE_ITEM, 1, null, "silk_touch:1,efficiency:5,unbreaking:3");
                case KitFill.K_AXE -> new Tok("minecraft:netherite_axe", 1, null, "sharpness:5");
                default -> new Tok(key, 1, null, "");
            };
        }

        @Override
        public Tok fill(Tok box, List<Tok> contents) {
            String k = box.item() + "#" + boxes.size();
            boxes.put(k, new ArrayList<>(contents));
            return new Tok(box.item(), 1, null, k);
        }

        final Map<String, List<Tok>> boxes = new LinkedHashMap<>();

        /** 资源里出现的搭路方块 / 食物（生产按 ItemCaps.block / food 认） */
        @Override public boolean block(Tok s) { return s.item().matches("minecraft:(end_stone|netherrack|obsidian|cobblestone|stone|.*_planks|deepslate|cobbled_deepslate|.*_log|.*_wood|dirt|.*_concrete|.*_wool|.*_terracotta|.*sandstone|.*_bricks?)"); }

        @Override public boolean food(Tok s) { return s.item().matches("minecraft:(bread|golden_carrot|cooked_.*|baked_potato|carrot|apple|steak)"); }

        @Override public void log(String fmt, Object... args) { logs.add(fmt + " " + java.util.Arrays.toString(args)); }
    }

    private static JsonObject resource(String name) throws Exception {
        try (var in = KitFillTest.class.getResourceAsStream("/fakesoldiers/" + name)) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static List<String> pipelineKitIds(JsonObject fixed) throws Exception {
        List<String> ids = new ArrayList<>(resource("faction_kits.json").getAsJsonObject("kits").keySet());
        ids.addAll(resource("kit_null.json").getAsJsonObject("kits").keySet());
        ids.removeAll(fixed.keySet());
        ids.removeAll(resource("kit_eras.json").getAsJsonObject("eras").keySet());
        ids.removeIf(Kits::isTokenOnlyKit);
        return ids;
    }

    private static final Pattern POTION = Pattern.compile("potion:\\\\?\"([^\"\\\\]+)");

    /** 底稿：faction_kits rows（同 Kits.slotIndex）或 kit_null.json（编解码器 JSON，同 NullKits.data） */
    static List<Tok> base(Ops o, String id) throws Exception {
        JsonObject kits = resource("faction_kits.json").getAsJsonObject("kits");
        if (kits.has(id)) {
            JsonObject data = kits.getAsJsonObject(id);
            if (data.has("rowsFrom")) data = kits.getAsJsonObject(data.get("rowsFrom").getAsString());
            return rows(data);
        }
        return codec(resource("kit_null.json").getAsJsonObject("kits").getAsJsonArray(id));
    }

    /** [格子, 物品字符串, 数量] 行 → 41 格（同 Kits.slotIndex；末影箱格 enderchest.N 不进背包） */
    static List<Tok> rows(JsonObject data) {
        List<Tok> items = new ArrayList<>(java.util.Collections.nCopies(41, Tok.EMPTY));
        for (JsonElement r : data.getAsJsonArray("rows")) {
            var row = r.getAsJsonArray();
            String slot = row.get(0).getAsString(), spec = row.get(1).getAsString();
            int at = slot.startsWith("hotbar.") ? Integer.parseInt(slot.substring(7)) : slot.startsWith("container.") ? Integer.parseInt(slot.substring(10))
                    : slot.startsWith("inventory.") ? 9 + Integer.parseInt(slot.substring(10))
                    : switch (slot) { case "armor.head" -> 36; case "armor.chest" -> 37; case "armor.legs" -> 38; case "armor.feet" -> 39; case "weapon.offhand" -> 40; case "weapon.mainhand" -> 0; default -> -1; };
            if (at < 0) continue;
            int b = spec.indexOf('[');
            String item = b < 0 ? spec : spec.substring(0, b), comps = b < 0 ? "" : spec.substring(b + 1, spec.length() - 1);
            Matcher m = POTION.matcher(comps);
            items.set(at, new Tok(item, row.get(2).getAsInt(), m.find() ? m.group(1) : null, comps));
        }
        return items;
    }

    /** 编解码器 JSON 的 41 格（空格 null）→ Tok；组件按 JSON 文本比较 */
    static List<Tok> codec(com.google.gson.JsonArray arr) {
        return codec(arr, 41);
    }

    /** 同上，size 格；导入时期的符号项 special 记成 special:&lt;种类&gt;（生产换成我方道具，Kits.eraItem） */
    static List<Tok> codec(com.google.gson.JsonArray arr, int size) {
        List<Tok> items = new ArrayList<>(java.util.Collections.nCopies(size, Tok.EMPTY));
        for (int i = 0; i < Math.min(arr.size(), size); i++) {
            if (arr.get(i) == null || arr.get(i).isJsonNull()) continue;
            JsonObject x = arr.get(i).getAsJsonObject();
            if (x.has("special")) {
                items.set(i, new Tok("special:" + x.get("special").getAsString(), 1, null, x.toString()));
                continue;
            }
            JsonObject c = x.has("components") ? x.getAsJsonObject("components") : new JsonObject();
            String potion = null;
            if (c.has("minecraft:potion_contents")) {
                JsonElement pc = c.get("minecraft:potion_contents");
                // 只有自定义效果、没有 potion 的（导入时期的自制药）药水 id 记 null，同 PotionContents.potion() 为空
                potion = pc.isJsonPrimitive() ? pc.getAsString() : pc.getAsJsonObject().has("potion") ? pc.getAsJsonObject().get("potion").getAsString() : null;
            }
            items.set(i, new Tok(x.get("id").getAsString(), x.has("count") ? x.get("count").getAsInt() : 1, potion, c.toString()));
        }
        return items;
    }

    /**
     * B0（design/kit_eras.md §3.5）：kit_null.json 逐格等于迁移前的来源 = 10-27 北方议会快照（测试基线 kit_null_baseline_1027.json）
     * 再过 KitFill.pickaxe（迁移前 NullKits.savedDefault 每次加载时补的镐）；镐那格核物品与三条附魔
     */
    @Test
    void kitNullEqualsTheNorthCouncilSnapshotPlusItsPickaxe() throws Exception {
        JsonObject baseline;
        try (var in = KitFillTest.class.getResourceAsStream("/fakesoldiers/kit_null_baseline_1027.json")) {
            baseline = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        JsonObject now = resource("kit_null.json").getAsJsonObject("kits");
        assertEquals(baseline.keySet(), now.keySet());
        for (String id : baseline.keySet()) {
            if ("null:soldier.jamato".equals(id)) continue;
            Ops o = new Ops();
            List<Tok> want = codec(baseline.getAsJsonArray(id)), got = codec(now.getAsJsonArray(id));
            Tok pick = o.make(KitFill.K_PICKAXE);
            KitFill.pickaxe(o, want, pick, id);
            assertTrue(o.logs.isEmpty(), id + " " + o.logs);
            // 超过 1 组的风弹已压缩为 1 组旋风棒（供战斗中 2×2 合成风弹）
            int windSeen = 0;
            boolean rodPlaced = false;
            for (int i = 0; i < 41; i++) {
                if ("minecraft:wind_charge".equals(want.get(i).item())) {
                    windSeen++;
                    if (windSeen > 1) {
                        if (!rodPlaced) {
                            want.set(i, new Tok("minecraft:breeze_rod", 64, null, "{}"));
                            rodPlaced = true;
                        } else {
                            want.set(i, Tok.EMPTY);
                        }
                    }
                }
            }
            int picks = 0;
            for (int i = 0; i < 41; i++) {
                if (want.get(i) == pick) {
                    picks++;
                    var e = now.getAsJsonArray(id).get(i).getAsJsonObject().getAsJsonObject("components").getAsJsonObject("minecraft:enchantments");
                    assertEquals(KitFill.PICKAXE_ITEM, got.get(i).item(), id + " slot " + i);
                    assertEquals(JsonParser.parseString("{\"minecraft:silk_touch\":1,\"minecraft:efficiency\":5,\"minecraft:unbreaking\":3}"), e, id + " slot " + i);
                } else assertEquals(want.get(i), got.get(i), id + " slot " + i);
            }
            assertEquals(1, picks, id);
        }
    }

    @Test
    void jamatoSoldierUsesTheHandCuratedVexBotReference() throws Exception {
        Ops o = new Ops();
        String id = "null:soldier.jamato";
        List<Tok> items = kit(o, id);
        List<Tok> main = items.subList(0, 36);
        assertTrue(main.stream().anyMatch(t -> t.item().equals("minecraft:bow") && t.comps().contains("minecraft:power")));
        assertTrue(main.stream().anyMatch(t -> t.item().equals(KitFill.TIPPED) && "minecraft:strong_harming".equals(t.potion())));
        assertTrue(main.stream().anyMatch(t -> t.item().equals("minecraft:shield") && t.comps().contains("minecraft:banner_patterns")));
        assertTrue(main.stream().anyMatch(t -> t.item().equals(KitFill.PICKAXE_ITEM) && t.comps().contains("minecraft:silk_touch")));
        assertTrue(main.stream().filter(t -> t.item().equals(KitFill.NETHERRACK)).mapToInt(Tok::count).sum() >= 64);
        assertTrue(items.subList(36, 40).stream().allMatch(t -> t.comps().contains("minecraft:flow")));
        assertEquals(KitFill.TOTEM, items.getLast().item());
        assertTrue(KitFill.used(o, items) <= KitFill.MAX_USED, o.logs.toString());
        assertEquals(9, Kits.builtinVersion(id));
    }

    static List<Tok> kit(Ops o, String id) throws Exception {
        List<Tok> items = base(o, id);
        KitFill.pipeline(o, id, items, () -> {});
        return items;
    }

    @Test
    void underscoreDefaultKeepsTheNullBannerShieldInOffhand() throws Exception {
        String family = KitFill.UNDERSCORE;
        String key = KitEras.families().get(family).defaultKey();
        assertEquals(family, key);
        assertFalse(KitEras.has(key));
        var items = kit(new Ops(), key);
        Tok shield = items.getLast();
        assertEquals("minecraft:shield", shield.item());
        assertTrue(shield.comps().contains("minecraft:base_color=\"white\""));
        var layers = Pattern.compile("pattern:\"minecraft:([^\"]+)\",color:\"([^\"]+)\"")
                .matcher(shield.comps()).results().map(m -> m.group(1) + "/" + m.group(2)).toList();
        assertEquals(List.of("small_stripes/black", "bricks/light_gray", "stripe_downright/black",
                "gradient/black", "gradient_up/black", "rhombus/black", "square_bottom_right/black",
                "square_top_left/black", "curly_border/black", "border/black", "circle/white"), layers);
        var hotbar = items.subList(0, 9);
        assertTrue(hotbar.stream().anyMatch(item -> item.item().equals("minecraft:elytra")));
        assertTrue(hotbar.stream().anyMatch(item -> item.item().equals("minecraft:firework_rocket")));
        var imported = KitEras.era(family + "._________");
        assertNotNull(imported);
        assertTrue(Kits.builtinVersion(key) > imported.ver());
    }

    @Test void everyJamatoKitUsesVanillaStacksAndKeepsReservedSpace() throws Exception {
        for (String id : List.of("null:soldier.jamato", "null:general.jamato", "null:commander.jamato")) {   // null:JamatoP 定格在 boss_kits.json（AG1128 R6.4）
            Ops o = new Ops(); var items = kit(o, id); int used = KitFill.used(o, items);
            assertTrue(used >= KitFill.FILL && used <= KitFill.MAX_USED, id + " used=" + used);
            for (var item : items) assertTrue(item.count() <= o.max(item), id + " " + item);
            if (id.equals("null:general.jamato")) {
                assertEquals(128, total(o, items, KitFill.OBSIDIAN));
                assertEquals(0, total(o, items, KitFill.NETHERRACK));
            }
        }
    }

    static final List<String> RANKS = List.of("null:soldier", "null:general", "null:commander", "person:_slicee", "null:wraith", KitFill.WRAITH_PRE_NULL,
            "null:soldier.jamato", "null:general.jamato", "null:commander.jamato");

    private static int total(Ops o, List<Tok> items, String item) {
        int n = 0;
        for (int i = 0; i < 41; i++) if (items.get(i).item().equals(item)) n += items.get(i).count();
        return n;
    }

    private static int boxed(Ops o, String item) {
        int n = 0;
        for (var l : o.boxes.values()) for (Tok t : l) if (t.item().equals(item)) n += t.count();
        return n;
    }

    @Test
    void everyRankFitsWithoutOverflowAndCarriesStealthAndBuffPotions() throws Exception {
        StringBuilder table = new StringBuilder();
        for (String id : RANKS) {
            Ops o = new Ops();
            List<Tok> items = kit(o, id);
            assertEquals(41, items.size(), id);
            for (Tok t : items) if (!o.isEmpty(t)) assertTrue(t.count() <= o.max(t), id + " stack over vanilla max: " + t);
            int used = KitFill.used(o, items);
            assertTrue(used <= KitFill.MAX_USED && used >= KitFill.FILL, id + " main slots used " + used + " (owner 11-08: leave 5 free)");
            assertTrue(o.logs.isEmpty(), id + " something did not fit: " + o.logs);
            int invis = KitFill.count(o, items, KitFill.SPLASH, KitFill.LONG_INVIS);
            assertTrue(invis >= STEALTH, id + " long splash invisibility in main " + invis);
            int s = KitFill.count(o, items, null, KitFill.STRENGTH), w = KitFill.count(o, items, null, KitFill.SWIFT), f = KitFill.count(o, items, null, KitFill.FIRE);
            // 主区占满的兵种（指挥官、Wraith）增益药按轮流少放，每种至少一瓶；其余照旧 ≥ 2
            int min = id.contains(":commander") || KitFill.wraith(id) ? 1 : KitFill.BUFF_MIN;
            assertTrue(s >= min && w >= min && f >= min, id + " buff potions " + s + "/" + w + "/" + f);
            assertEquals(1, items.subList(0, 36).stream().filter(t -> t.item().equals(KitFill.ENDER_CHEST)).count(), id + " exactly one ender chest stack");
            assertTrue(items.subList(0, 36).stream().anyMatch(t -> t.item().endsWith("_pickaxe")), id + " pickaxe");
            table.append(String.format("%-18s used=%d invis=%d S/Sw/F=%d/%d/%d totem(main)=%d xp(main)=%d box(totem/xp)=%d/%d%n", id, used, invis, s, w, f,
                    total(o, items, KitFill.TOTEM), total(o, items, KitFill.XP), boxed(o, KitFill.TOTEM), boxed(o, KitFill.XP)));
        }
        System.out.print(table);
    }

    /** 作者 11-14：两时期不再是逐格复制；将军都带黑曜石，JamatoP 的补给另配。 */
    @Test
    void bothGeneralsKeepTheirAxeAndEraBuildingMaterial() throws Exception {
        for (String id : List.of("null:general", "null:general.jamato")) {
            Ops o = new Ops(); var items = kit(o, id);
            assertTrue(items.subList(0, 36).stream().anyMatch(t -> t.item().equals("minecraft:netherite_axe")), id + " axe");
            assertEquals(128, total(o, items, KitFill.OBSIDIAN), id + " obsidian");
            assertEquals(0, total(o, items, KitFill.NETHERRACK), id + " no netherrack");
        }
        for (String rank : List.of("soldier", "commander")) {
            Ops o = new Ops(); var items = kit(o, "null:" + rank + ".jamato");
            assertTrue(total(o, items, KitFill.NETHERRACK) > 0, rank + " Nether bridge blocks");
            assertEquals(0, total(o, items, KitFill.END_STONE), rank + " no End stone");
        }
    }

    /** 合并 v3-react（P-83）后的将军：黑曜石封顶 128（格位、数量同原末地石）、没有末地石，本批的隐身 / 斧 / 增益药都在，主区 ≤ 36 */
    @Test
    void generalKeepsObsidianCappedAt128AlongsideTheFillItems() throws Exception {
        Ops o = new Ops();
        List<Tok> items = kit(o, "null:general");
        assertEquals(KitFill.END_STONE_MAX, total(o, items, KitFill.OBSIDIAN), "obsidian capped at 128");
        assertEquals(0, total(o, items, KitFill.END_STONE), "no end stone");
        assertTrue(KitFill.count(o, items, KitFill.SPLASH, KitFill.LONG_INVIS) >= STEALTH, "2 long splash invisibility");
        assertTrue(items.subList(0, 36).stream().anyMatch(t -> t.item().equals("minecraft:netherite_axe")), "axe");
        assertTrue(KitFill.used(o, items) <= 36 && o.logs.isEmpty(), "fits: " + KitFill.used(o, items) + " " + o.logs);
    }

    @Test
    void roleKitsKeepTheirBudgetAndPutBuffPotionsBeforeReserves() throws Exception {
        for (String id : List.of(KitFill.WRAITH, KitFill.WRAITH_PRE_NULL, KitFill.UNDERSCORE)) {
            Ops o = new Ops();
            List<Tok> items = kit(o, id);
            assertEquals(2, o.boxes.size(), id + " two supply boxes");
            // design/wraith.md §6 预算：主包 + 盒合计不变
            boolean wraith = KitFill.wraith(id);
            int notch = wraith ? 64 : 16;
            for (var e : Map.of(KitFill.TOTEM, 10, KitFill.XP, 320, KitFill.APPLE, 128, KitFill.NOTCH, notch, KitFill.PEARL, 96, "minecraft:firework_rocket", 192).entrySet())
                assertEquals(e.getValue(), total(o, items, e.getKey()) + boxed(o, e.getKey()), id + " " + e.getKey() + " budget");
            assertTrue(total(o, items, KitFill.TOTEM) >= 2, id + " keeps totems at hand");
            int invis = KitFill.count(o, items, KitFill.SPLASH, KitFill.LONG_INVIS);
            int boxedInvis = 0;
            for (var l : o.boxes.values()) for (Tok t : l) if (KitFill.LONG_INVIS.equals(t.potion())) boxedInvis += t.count();
            if (wraith) {
                assertEquals(12, invis + boxedInvis, "Wraith keeps 12 long splash invisibility");
                assertTrue(invis >= 3, "Wraith self-splash stock stays outside the boxes");
                assertTrue(KitFill.count(o, items, KitFill.TIPPED, KitFill.SLOW_FALLING) >= 64, "Wraith carries slow-falling arrows instead of plain arrows");
                assertEquals(0, total(o, items, KitFill.ARROW), "Wraith has no plain arrows left in main inventory");
            } else {
                assertEquals(5, KitFill.count(o, items, KitFill.SPLASH, KitFill.INVIS), "_________ keeps the five original splash potions");
                assertTrue(invis >= STEALTH, "_________ gets long splash potions for stealth deployment");
                assertTrue(items.stream().anyMatch(t -> t.item().equals(KitFill.PICKAXE_ITEM) && t.comps().contains("silk_touch:1")),
                        "_________ can recover ender chests");
            }
        }
    }

    /** design/wraith.md §6：每个 Wraith 变体（三职业 × 两时期）主包至少 3 瓶长效喷溅隐身，合计仍是 12 瓶（12-10 录像主包 0 瓶） */
    @Test
    void everyWraithVariantCarriesThreeInvisibilityInMain() throws Exception {
        List<String> ids = new ArrayList<>(resource("faction_kits.json").getAsJsonObject("kits").keySet());
        ids.removeIf(id -> !KitFill.wraith(id));
        assertTrue(ids.size() >= 6, "three Wraith jobs × two eras: " + ids);
        for (String id : ids) {
            Ops o = new Ops();
            List<Tok> items = kit(o, id);
            int main = KitFill.count(o, items, KitFill.SPLASH, KitFill.LONG_INVIS), boxed = 0;
            for (var l : o.boxes.values()) for (Tok t : l) if (KitFill.LONG_INVIS.equals(t.potion())) boxed += t.count();
            System.out.printf("%-26s invis main=%d box=%d%n", id, main, boxed);
            assertTrue(main >= 3, id + " long splash invisibility in main " + main);
            assertEquals(12, main + boxed, id + " invisibility budget");
            assertTrue(KitFill.used(o, items) <= KitFill.MAX_USED && o.logs.isEmpty(), id + " fits: " + KitFill.used(o, items) + " " + o.logs);
        }
    }

    /**
     * 作者 11-08「kit 药水都换成喷的，不要喝的」：资源里每一套内置 kit（faction_kits rows 含 MCTiers、北方议会快照）底稿本身没有饮用药水，
     * 过完生产同一条路（tier:* 只过 KitFill.splash，其余过 pipeline）主区、护甲、副手、补给盒里都没有
     */
    @Test
    void noBuiltInKitCarriesADrinkablePotion() throws Exception {
        List<String> ids = pipelineKitIds(resource("boss_kits.json"));
        assertTrue(ids.size() > 30, "all built-in kits (imported persons are tested apart): " + ids.size());
        for (String id : ids) {
            Ops o = new Ops();
            List<Tok> items = base(o, id);
            for (Tok t : items) assertNotEquals(KitFill.DRINK, t.item(), id + " data still lists a drinkable potion: " + t);
            if (id.startsWith("tier:")) KitFill.splash(o, items);
            else KitFill.pipeline(o, id, items, () -> {});
            for (Tok t : items) assertNotEquals(KitFill.DRINK, t.item(), id + " drinkable potion after the pipeline: " + t);
            for (var box : o.boxes.values()) for (Tok t : box) assertNotEquals(KitFill.DRINK, t.item(), id + " drinkable potion in a supply box: " + t);
        }
    }

    /** KitFill.splash：饮用药水换成同一药水 id 的喷溅药水、数量不变；水瓶不动，喷溅 / 别的物品不动 */
    @Test
    void splashSwapsEveryDrinkForTheSameSplashPotion() {
        Ops o = new Ops();
        List<Tok> items = new ArrayList<>(java.util.Collections.nCopies(41, Tok.EMPTY));
        items.set(0, new Tok(KitFill.DRINK, 1, "minecraft:strong_healing", "potion=minecraft:strong_healing"));
        items.set(9, new Tok(KitFill.DRINK, 1, "minecraft:long_regeneration", ""));
        items.set(10, new Tok(KitFill.DRINK, 1, "minecraft:water", ""));
        items.set(11, new Tok(KitFill.SPLASH, 1, KitFill.STRENGTH, "potion=" + KitFill.STRENGTH));
        items.set(40, new Tok(KitFill.DRINK, 1, "minecraft:turtle_master", ""));
        KitFill.splash(o, items);
        assertEquals(new Tok(KitFill.SPLASH, 1, "minecraft:strong_healing", "potion=minecraft:strong_healing"), items.get(0));
        assertEquals(KitFill.SPLASH, items.get(9).item());
        assertEquals("minecraft:long_regeneration", items.get(9).potion());
        assertEquals(KitFill.DRINK, items.get(10).item(), "a water bottle has no effect to splash");
        assertEquals(new Tok(KitFill.SPLASH, 1, KitFill.STRENGTH, "potion=" + KitFill.STRENGTH), items.get(11));
        assertEquals("minecraft:turtle_master", items.get(40).potion(), "off hand too");
        assertEquals(KitFill.SPLASH, items.get(40).item());
    }

    /** 豁免名单（作者 11-08 确认）：MCTiers 标准 kit 与首领 kit 保持原样，与生产的 KitFill.reserveExempt 一致 */
    // 作者 11-15 晚：JamatoP 首领 kit（玩家 / boss 用）同 null:leader 豁免预留，好多带神龟药水
    static final Set<String> EXEMPT = Set.of("null:SpokeIsHere", "null:JamatoP", "tier:mace", "tier:smp", "tier:nethop", "tier:pot", "tier:sword", "tier:axe", "tier:uhc");

    /**
     * 除 MCTiers 标准 kit 与首领 kit 外，每一套内置 kit（faction_kits rows、北方议会快照）过完流水线主区 0–35 至少空 RESERVE 格；
     * 腾格只去掉多余的方块 / 食物（各留一组），装备、药水、图腾、珍珠、武器、工具件数与底稿相同
     */
    @Test
    void everyBuiltInKitLeavesReservedSpace() throws Exception {
        List<String> ids = pipelineKitIds(resource("boss_kits.json"));
        StringBuilder table = new StringBuilder();
        for (String id : ids) {
            assertEquals(EXEMPT.contains(id), KitFill.reserveExempt(id), id + " exemption list");
            if (EXEMPT.contains(id)) continue;
            Ops o = new Ops();
            List<Tok> base = base(o, id), items = new ArrayList<>(base);
            KitFill.pipeline(o, id, items, () -> {});
            int free = 36 - KitFill.used(o, items);
            assertTrue(free >= KitFill.RESERVE, id + " leaves " + free + " free main slots");
            for (Tok t : base) {
                if (o.isEmpty(t) || o.block(t) || o.food(t)) continue;
                long want = base.stream().filter(x -> x.item().equals(t.item()) && java.util.Objects.equals(x.potion(), t.potion())).mapToInt(Tok::count).sum();
                long have = items.stream().filter(x -> x.item().equals(t.item()) && java.util.Objects.equals(x.potion(), t.potion())).mapToInt(Tok::count).sum()
                        + o.boxes.values().stream().flatMap(List::stream).filter(x -> x.item().equals(t.item()) && java.util.Objects.equals(x.potion(), t.potion())).mapToInt(Tok::count).sum();
                // Wraith 的普通隐身换成长效（同一瓶数），按药水 id 数会对不上
                if (KitFill.wraith(id) && KitFill.INVIS.equals(t.potion())) continue;
                // 将军与 Wraith 的普通箭换成同数缓降箭
                if ((id.startsWith("null:general") || KitFill.wraith(id)) && KitFill.ARROW.equals(t.item())) continue;
                assertTrue(have >= want, id + " lost " + t.item() + " " + t.potion() + ": " + have + " of " + want);
            }
            table.append(String.format("%-20s free=%d%n", id, free));
        }
        System.out.print(table);
    }

    /** 腾格的顺序：先多余的方块（留第一组）、再多余的食物（留第一组），装备不动；只剩各一组时腾不出 */
    @Test
    void freeingASlotTakesSurplusBlocksThenSurplusFood() {
        Ops o = new Ops();
        List<Tok> items = new ArrayList<>(java.util.Collections.nCopies(41, Tok.EMPTY));
        for (int i = 0; i < 36; i++) items.set(i, new Tok("minecraft:netherite_sword", 1, null, "s" + i));
        items.set(4, new Tok(KitFill.END_STONE, 64, null, ""));
        items.set(20, new Tok(KitFill.END_STONE, 64, null, ""));
        items.set(8, new Tok("minecraft:bread", 16, null, ""));
        items.set(30, new Tok("minecraft:bread", 16, null, ""));
        assertTrue(KitFill.free(o, items, null));
        assertTrue(o.isEmpty(items.get(20)), "surplus block stack first");
        assertTrue(KitFill.free(o, items, null));
        assertTrue(o.isEmpty(items.get(30)), "then surplus food");
        assertFalse(KitFill.free(o, items, null), "one block stack and one food stack stay");
        assertEquals(KitFill.END_STONE, items.get(4).item());
        assertEquals("minecraft:bread", items.get(8).item());
        List<Tok> box = new ArrayList<>(java.util.Collections.nCopies(27, Tok.EMPTY));
        items.set(31, new Tok("minecraft:bread", 16, null, ""));
        assertTrue(KitFill.free(o, items, box));
        assertEquals("minecraft:bread", box.get(0).item(), "role kits move the stack into the reserve box");
    }

    /** 达到 MAX_USED 后，没有多余方块 / 食物时增益药一瓶都不加；FILL 填充不越过 */
    @Test
    void refillStopsAtReservedSpace() {
        Ops o = new Ops();
        List<Tok> items = new ArrayList<>(java.util.Collections.nCopies(41, Tok.EMPTY));
        for (int i = 0; i < KitFill.MAX_USED; i++) items.set(i, new Tok("minecraft:netherite_sword", 1, null, "s" + i));
        KitFill.potions(o, items);
        KitFill.fillPotions(o, items, 0);
        assertEquals(KitFill.MAX_USED, KitFill.used(o, items));
        KitFill.enderChest(o, "x", items);
        assertEquals(KitFill.MAX_USED, KitFill.used(o, items), "no ender chest either");
        items.set(0, Tok.EMPTY);
        KitFill.potions(o, items);
        KitFill.fillPotions(o, items, 0);
        assertEquals(KitFill.MAX_USED, KitFill.used(o, items), "one slot opens, one potion goes in, then it stops");
    }

    /** 底稿版本：改了内容的内置 kit 升版（存档里没改过的照内置更新的老路换新） */
    @Test
    void splashKitsBumpTheirBuiltinVersion() throws Exception {
        JsonObject ids = resource("faction_kits.json").getAsJsonObject("builtinVersions").getAsJsonObject("ids");
        assertTrue(ids.get("person:_________").getAsInt() >= 6, "_________ 5 → 6");
        assertTrue(ids.get("person:JamatoP").getAsInt() >= 4, "fac:JamatoP default 3 → 4");
    }

    /**
     * 将军 kit 的斧在背包：快捷栏不排序（player_layer_1213 §5 第 1 条），出生整理不动 kit 的快捷栏、斧留在背包；珍珠用完空出格也不补斧
     * （斧不是关键物；破盾要用时由 Brain 统一前奏当场取，MainSlotTest.axeOnlyInTheBackpackIsFetchedThenBreaksTheShield）
     */
    @Test
    void generalAxeStaysInTheBackpack() {
        var inv = new io.github.noncontextual.playerecho.brain.control.LoadoutPlan.Inv();
        String[] hot = {"CROSSBOW", "SWORD", "APPLE", "TOTEM", "BLOCKS", "PEARL", "SHIELD", "FIREWORK", "FOOD"};
        System.arraycopy(hot, 0, inv.kinds, 0, 9);
        inv.kinds[20] = "AXE";
        var carried = io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx.carried(inv.kinds, null, false);
        int[] spawn = io.github.noncontextual.playerecho.brain.control.LoadoutPlan.plan(inv, new io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx(null, 20, true, false, carried)).perm();
        for (int h = 0; h < 9; h++) assertEquals(h, spawn[h], "kit slot " + h);
        inv.kinds[5] = null;
        assertNull(io.github.noncontextual.playerecho.brain.control.LoadoutPlan.plan(inv, new io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx(null, 20, false, false, carried)).next(), "pearls spent: the freed slot is not filled with the axe");
    }
    // ---------------- 搭路方块与导入时期（design/kit_eras.md §1.5、§2.6） ----------------

    private static Tok t(String item, int n) {
        return new Tok(item, n, null, "");
    }

    private static List<Tok> slots(int size) {
        return new ArrayList<>(java.util.Collections.nCopies(size, Tok.EMPTY));
    }

    /** 主区、护甲、副手、末影箱与备用盒里这种物品的总数 */
    private static int everywhere(Ops o, List<Tok> items, List<Tok> ender, String item) {
        int n = total(o, items, item);
        for (Tok x : ender) if (x.item().equals(item)) n += x.count();
        return n + boxed(o, item);
    }

    /** 作者 11-28「所有 kit 都保留一组」：每套过流水线的内置 kit 发放后主区有一组搭路方块；定格的首领 kit 原样也有 */
    @Test
    void everyBuiltInKitCarriesABuildingBlockStack() throws Exception {
        JsonObject boss = resource("boss_kits.json");
        List<String> missing = new ArrayList<>();
        for (String id : pipelineKitIds(boss)) {
            if (id.startsWith("tier:")) continue;
            Ops o = new Ops();
            List<Tok> items = base(o, id);
            KitFill.pipeline(o, id, items, () -> {});
            if (items.subList(0, 36).stream().noneMatch(o::block)) missing.add(id);
        }
        for (String id : boss.keySet()) {
            JsonObject b = boss.getAsJsonObject(id);
            if (!b.has("items")) continue;
            Ops o = new Ops();
            if (codec(b.getAsJsonArray("items")).subList(0, 36).stream().noneMatch(o::block)) missing.add(id + "（boss_kits）");
        }
        assertEquals(List.of(), missing);
    }

    @Test
    void importedEraWithoutBlocksGetsOneCobblestoneStack() {
        Ops o = new Ops();
        List<Tok> items = slots(41), ender = slots(27);
        items.set(0, t("minecraft:netherite_sword", 1));
        items.set(9, t(KitFill.APPLE, 64));
        KitFill.imported(o, "person:T", items, ender, List.of());
        assertEquals(64, total(o, items, KitFill.COBBLESTONE));
        assertEquals(3, KitFill.used(o, items));
    }

    /** 36 格满：多余的金苹果（留第一组）从高格号往低进备用盒，盒放末影箱第一格；装备与第一组方块不动 */
    @Test
    void importedFullKitBoxesSurplusIntoTheEnderChest() {
        Ops o = new Ops();
        List<Tok> items = slots(41), ender = slots(27);
        for (int i = 0; i < 20; i++) items.set(i, new Tok("minecraft:netherite_sword", 1, null, "s" + i));
        for (int i = 20; i < 36; i++) items.set(i, t(KitFill.APPLE, 64));
        items.set(21, t(KitFill.COBBLESTONE, 64));
        KitFill.imported(o, "person:T", items, ender, List.of());
        assertEquals(KitFill.MAX_USED, KitFill.used(o, items));
        assertEquals("minecraft:lime_shulker_box", ender.get(0).item());
        assertEquals(KitFill.RESERVE * 64, boxed(o, KitFill.APPLE));
        assertEquals(15 * 64, everywhere(o, items, ender, KitFill.APPLE));
        assertEquals(20, items.subList(0, 36).stream().filter(x -> x.item().equals("minecraft:netherite_sword")).count());
        assertEquals(64, total(o, items, KitFill.COBBLESTONE));
    }

    /** 拆出的组先补主区空格到 MAX_USED，余下进盒；背包原有的潜影盒直接挪进末影箱 */
    @Test
    void importedSplitStacksFillToTheCapThenGoIntoABox() {
        Ops o = new Ops();
        List<Tok> items = slots(41), ender = slots(27);
        int startUsed = KitFill.MAX_USED - 2;
        for (int i = 0; i < startUsed; i++) items.set(i, new Tok("minecraft:netherite_sword", 1, null, "s" + i));
        items.set(4, t(KitFill.COBBLESTONE, 64));
        List<Tok> extra = new ArrayList<>();
        for (int i = 0; i < 6; i++) extra.add(t(KitFill.TOTEM, 1));
        KitFill.imported(o, "person:T", items, ender, extra);
        assertEquals(KitFill.MAX_USED, KitFill.used(o, items));
        assertEquals(2, total(o, items, KitFill.TOTEM));
        assertEquals(4, boxed(o, KitFill.TOTEM));
        Ops p = new Ops();
        List<Tok> full = slots(41), chest = slots(27);
        for (int i = 0; i < 34; i++) full.set(i, new Tok("minecraft:netherite_sword", 1, null, "s" + i));
        full.set(4, t(KitFill.COBBLESTONE, 64));
        full.set(34, t("minecraft:red_shulker_box", 1));
        full.set(35, t("minecraft:blue_shulker_box", 1));
        KitFill.imported(p, "person:T", full, chest, List.of());
        assertEquals(KitFill.MAX_USED, KitFill.used(p, full));
        assertEquals("minecraft:red_shulker_box", chest.get(0).item());
    }

    /** 导入器标了 reserveExempt 的时期（腾不出）：主区原样，拆出的组照样入盒 */
    @Test
    void exemptImportedEraKeepsItsMainAreaAndStillBoxesSplitStacks() {
        KitEras.set(JsonParser.parseString("{\"families\":{},\"eras\":{\"person:T.x\":{\"family\":\"person:T\",\"period\":\"p\",\"source\":\"s\","
                + "\"ver\":1,\"reserveExempt\":true,\"nonLeaderPeriod\":false,\"items\":[],\"ender\":[]}}}").getAsJsonObject());
        try {
            assertTrue(KitFill.reserveExempt("person:T.x"));
            Ops o = new Ops();
            List<Tok> items = slots(41), ender = slots(27);
            for (int i = 0; i < 36; i++) items.set(i, new Tok("minecraft:netherite_sword", 1, null, "s" + i));
            items.set(4, t(KitFill.COBBLESTONE, 64));
            KitFill.imported(o, "person:T.x", items, ender, List.of(t(KitFill.TOTEM, 1), t(KitFill.TOTEM, 1)));
            assertEquals(36, KitFill.used(o, items));
            assertEquals(2, boxed(o, KitFill.TOTEM));
            assertTrue(o.logs.isEmpty(), o.logs.toString());
        } finally {
            EquipmentFixtures.reset();
        }
    }

    /** 导入器样本（tools/vexbot/fixtures → kit_eras_sample.json）：每个时期过 KitFill.imported 后留 RESERVE 格（豁免除外）、有方块、物品一件不少 */
    @Test
    void everySampleEraFitsKeepsBlocksAndLosesNothing() throws Exception {
        JsonObject sample;
        try (var in = KitFillTest.class.getResourceAsStream("/fakesoldiers/kit_eras_sample.json")) {
            sample = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        KitEras.set(sample);
        try {
            assertTrue(KitEras.eras().size() >= 10, "sample eras: " + KitEras.eras().size());
            for (KitEras.Era e : KitEras.eras().values()) {
                Ops o = new Ops();
                List<Tok> items = codec(e.items()), ender = codec(e.ender(), 27), extra = codec(e.extra(), e.extra().size());
                Map<String, Integer> before = new java.util.TreeMap<>();
                for (List<Tok> l : List.of(items, ender, extra)) for (Tok x : l) if (!o.isEmpty(x)) before.merge(x.item(), x.count(), Integer::sum);
                KitFill.imported(o, e.key(), items, ender, extra);
                assertTrue(e.reserveExempt() || KitFill.used(o, items) <= KitFill.MAX_USED, e.key() + " used " + KitFill.used(o, items));
                assertTrue(items.subList(0, 36).stream().anyMatch(o::block), e.key() + " has no building blocks");
                // 末影箱装不下全部备用盒时记日志（导入报告「末影箱装不下」同列），不静默丢
                boolean logged = o.logs.stream().anyMatch(l -> l.contains("放不下备用盒"));
                for (var b : before.entrySet())
                    if (!b.getKey().equals(KitFill.DRINK) && !b.getKey().equals(KitFill.SPLASH))
                        assertTrue(logged || everywhere(o, items, ender, b.getKey()) >= b.getValue(), e.key() + " lost " + b.getKey());
            }
        } finally {
            EquipmentFixtures.reset();
        }
    }
}
