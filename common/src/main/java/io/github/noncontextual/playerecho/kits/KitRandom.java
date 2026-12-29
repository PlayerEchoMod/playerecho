package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.world.WorldState;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** kit 级随机化（design/player_layer_1213.md §2b；默认函数 fakesoldiers/kit_random.json，每套 kit 开了哪几项存 kitRandom） */
public final class KitRandom {
    private KitRandom() {}

    public static final String KEY = "kitRandom";

    /** 执行顺序即声明顺序 */
    public enum Step {
        REPLACE("replace", "随机替换"), JUNK("junk", "随机杂物"), ENCHANT("enchant", "随机附魔"), DURABILITY("durability", "随机耐久"), COUNT("count", "随机数量");

        public final String key, label;

        Step(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    public enum Category { ARMOR, SWORD, TOOLS, BLOCKS, SUPPLIES }

    private static final String GEAR = "(wooden|stone|copper|iron|golden|diamond|netherite)";
    private static final Pattern ARMOR = Pattern.compile("minecraft:(leather|chainmail|copper|iron|golden|diamond|netherite)_(helmet|chestplate|leggings|boots)"),
            SWORD = Pattern.compile("minecraft:" + GEAR + "_(sword)"), TOOLS = Pattern.compile("minecraft:" + GEAR + "_(pickaxe|axe|shovel|hoe)");

    record Table(Map<Category, Choice> replace, Dist dye, Dist trim, Dist junkPieces, Choice junkKinds, Dist junkCount,
                 Dist enchantChance, Dist enchantLevel, Dist durability, Dist count) {}

    /** 预设方案：changes 是相对默认表的差异，自建方案的 base 链最终落到这里 */
    public record Plan(String name, String base, JsonObject changes) {
        public Plan {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("name is empty");
            checkChanges(changes);
            changes = changes.deepCopy();
        }

        @Override public JsonObject changes() { return changes.deepCopy(); }
    }

    public static final String PRESET = "preset:", NONE = PRESET + "none";
    /** 自建方案沿 base 最多串几层 */
    public static final int MAX_CUSTOM_DEPTH = 3;
    /** 细项路径，开关写 路径.enabled（缺省开），值写 路径 */
    public static final List<String> CHOICES = List.of("replace.armor", "replace.sword", "replace.tools", "replace.blocks", "replace.supplies", "junk.kinds"),
            FUNCTIONS = List.of("replace.dye.chance", "replace.trim.chance", "junk.pieces", "junk.count", "enchant.chance", "enchant.level", "durability.left", "count.factor");

    /** 单格设置（pecho_ui_1214 §4.4 第 2 层）：kitCells[Kits.spawnRef]["格"] = {chance, count, replace, lootTable, durability.left, replace / enchant / trim.enabled} */
    public static final String CELLS = "kitCells", CHANCE = "chance", AMOUNT = "count", SWAP = "replace", LOOT_TABLE = "lootTable", WEAR = "durability.left", ENCHANTS = "enchant", TRIMS = "trim";
    /** kit 协议扩展布尔键（docs/design/kit_protocol_1215.md §3.2）：换材质保纹饰/染色、盔甲成套抽材质 */
    public static final String KEEP_LOOK = "replace.armor.keepLook", COHERENT = "replace.armor.coherent";
    private static final List<String> BOOL_OPTIONS = List.of(KEEP_LOOK, COHERENT);
    private static final List<String> CELL_SWITCHES = List.of(SWAP, ENCHANTS, TRIMS);

    private static Table table;
    private static Map<String, Plan> presets;
    private static Map<String, JsonElement> defaults;
    private static Map<String, String> bindings;

    static synchronized Table table() {
        if (table == null) load();
        return table;
    }

    /** preset:<键> → 预设方案，按文件顺序 */
    public static synchronized Map<String, Plan> presets() {
        if (presets == null) load();
        return presets;
    }

    private static void load() {
        try (var in = KitRandom.class.getResourceAsStream("/fakesoldiers/kit_random.json")) {
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            table = parse(root);
            Map<String, JsonElement> raw = new LinkedHashMap<>();
            for (String key : CHOICES) raw.put(key, at(root, key));
            for (String key : FUNCTIONS) raw.put(key, at(root, switch (key) {
                case "replace.dye.chance", "replace.trim.chance" -> key.substring(0, key.length() - ".chance".length());
                case "durability.left", "count.factor" -> key.substring(0, key.indexOf('.'));
                default -> key;
            }));
            defaults = java.util.Collections.unmodifiableMap(raw);
            Map<String, Plan> out = new LinkedHashMap<>();
            for (var e : root.getAsJsonObject("presets").entrySet()) {
                JsonObject row = e.getValue().getAsJsonObject();
                out.put(PRESET + e.getKey(), new Plan(row.get("name").getAsString(), null, row.getAsJsonObject("changes")));
            }
            if (!out.containsKey(NONE) || !out.get(NONE).changes().isEmpty()) throw new IllegalArgumentException("presets.none must be empty");
            presets = java.util.Collections.unmodifiableMap(out);
            Map<String, String> bound = new LinkedHashMap<>();
            for (var e : root.getAsJsonObject("bindings").entrySet()) {
                if (!out.containsKey(e.getValue().getAsString())) throw new IllegalArgumentException("bindings." + e.getKey());
                bound.put(e.getKey(), e.getValue().getAsString());
            }
            bindings = java.util.Collections.unmodifiableMap(bound);
        } catch (Exception e) {
            throw new IllegalStateException("kit_random.json", e);
        }
    }

    private static JsonElement at(JsonObject root, String path) {
        JsonElement e = root;
        for (String part : path.split("\\.")) e = e.getAsJsonObject().get(part);
        return e.deepCopy();
    }

    /** 细项（CHOICES、FUNCTIONS 的路径）在默认表里的原写法 */
    public static synchronized JsonElement defaults(String path) {
        if (defaults == null) load();
        return defaults.get(path).deepCopy();
    }

    static Table parse(JsonObject o) {
        JsonObject r = o.getAsJsonObject("replace"), j = o.getAsJsonObject("junk"), e = o.getAsJsonObject("enchant");
        Map<Category, Choice> replace = new LinkedHashMap<>();
        for (Category c : Category.values()) replace.put(c, Choice.parse(r.get(c.name().toLowerCase(Locale.ROOT))));
        return new Table(Map.copyOf(replace), DistJson.parse(r.get("dye")), DistJson.parse(r.get("trim")),
                DistJson.parse(j.get("pieces")), Choice.parse(j.get("kinds")), DistJson.parse(j.get("count")),
                DistJson.parse(e.get("chance")), DistJson.parse(e.get("level")), DistJson.parse(o.get("durability")), DistJson.parse(o.get("count")));
    }

    // ---------------- 存档：每套 kit（Kits.spawnRef）绑定一个方案 ----------------

    /** 差异里开着的步骤（步骤开关缺省为关） */
    public static Set<Step> enabled(JsonObject changes) {
        Set<Step> out = EnumSet.noneOf(Step.class);
        for (Step step : Step.values()) {
            String key = step.key + ".enabled";
            if (changes.has(key) && changes.get(key).getAsBoolean()) out.add(step);
        }
        return out;
    }

    /** 这套 kit（Kits.spawnRef）绑定的方案引用：玩家绑的优先，没绑用 kit_random.json bindings 里的默认方案；都没有为 null */
    public static String binding(JsonObject root, String ref) {
        if (ref == null) return null;
        if (root.get(KEY) instanceof JsonObject all && all.get(ref) instanceof JsonPrimitive plan && plan.isString()) return plan.getAsString();
        return builtinBindings().get(ref);
    }

    /** 内置 kit id → 默认方案（kit_random.json bindings） */
    public static synchronized Map<String, String> builtinBindings() {
        if (bindings == null) load();
        return bindings;
    }

    /** 这套 kit 实际生效的差异；没绑或方案链断了为空 = 不随机 */
    public static JsonObject changes(JsonObject root, String ref) {
        String plan = binding(root, ref);
        return plan == null ? new JsonObject() : effective(root, plan);
    }

    /** 方案沿 base 合并后的差异：每项取最近一层写过的值，最后是预设；链断、成环或超过三层自建为空 */
    public static JsonObject effective(JsonObject root, String plan) {
        JsonObject result = new JsonObject();
        var layers = layers(root, plan);
        if (layers == null) return result;
        for (Plan layer : layers) layer.changes().entrySet().forEach(e -> { if (!result.has(e.getKey())) result.add(e.getKey(), e.getValue()); });
        return result;
    }

    /** 某项差异来自链上第几层（0 = 方案本身），只来自默认表为 -1 */
    public static int source(JsonObject root, String plan, String key) {
        var layers = layers(root, plan);
        for (int i = 0; layers != null && i < layers.size(); i++) if (layers.get(i).changes().has(key)) return i;
        return -1;
    }

    /** 从方案本身到预设的各层；断链、成环或超过三层自建为 null */
    public static List<Plan> layers(JsonObject root, String plan) {
        List<Plan> out = new ArrayList<>();
        JsonArray rows = root.get("kitPlans") instanceof JsonObject t && t.get("rows") instanceof JsonArray r ? r : new JsonArray();
        String id = plan;
        while (id != null && id.startsWith("custom:")) {
            int no = KitStore.customNumber(new JsonPrimitive(id.substring("custom:".length())));
            int index = no > 0 && id.equals("custom:" + no) ? KitStore.rowIndex(rows, no) : -1;
            if (index < 0 || out.size() >= MAX_CUSTOM_DEPTH) return null;
            Plan row;
            try {
                row = plan(rows.get(index).getAsJsonObject());
            } catch (RuntimeException bad) {
                io.github.noncontextual.playerecho.brain.core.ModLog.dataFailure("kitPlans." + no, bad);
                return null;
            }
            out.add(row);
            id = row.base();
        }
        Plan preset = id == null ? null : presets().get(id);
        if (preset == null) return null;
        out.add(preset);
        return out;
    }

    /** 自建方案行 {no?, name, base, changes} */
    public static Plan plan(JsonObject row) {
        for (String key : row.keySet())
            if (!List.of("no", "name", "base", "changes").contains(key)) throw new IllegalArgumentException("kitPlan." + key);
        if (!(row.get("base") instanceof JsonPrimitive base) || !base.isString()) throw new IllegalArgumentException("base");
        if (!(row.get("changes") instanceof JsonObject changes)) throw new IllegalArgumentException("changes");
        return new Plan(row.get("name") instanceof JsonPrimitive n && n.isString() ? n.getAsString() : null, base.getAsString(), changes);
    }

    public static void checkChanges(JsonObject changes) {
        if (changes == null) throw new IllegalArgumentException("changes");
        for (var e : changes.entrySet()) {
            String key = e.getKey();
            if (key.endsWith(".enabled")) {
                String path = key.substring(0, key.length() - ".enabled".length());
                if ((java.util.Arrays.stream(Step.values()).anyMatch(step -> step.key.equals(path)) || CHOICES.contains(path) || FUNCTIONS.contains(path))
                        && e.getValue() instanceof JsonPrimitive p && p.isBoolean()) continue;
            } else if (BOOL_OPTIONS.contains(key)) {
                if (e.getValue() instanceof JsonPrimitive p && p.isBoolean()) continue;
            } else if (FUNCTIONS.contains(key)) {
                DistJson.parse(e.getValue());
                continue;
            } else if (CHOICES.contains(key) && DistJson.isCategorical(e.getValue())) {
                Choice choice = Choice.parse(e.getValue());
                Pattern label = switch (key) {
                    case "replace.armor" -> Pattern.compile("leather|chainmail|copper|iron|golden|diamond|netherite");
                    case "replace.sword", "replace.tools" -> Pattern.compile(GEAR);
                    default -> Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
                };
                if (choice.labels().stream().allMatch(l -> label.matcher(l).matches())) continue;
            }
            throw new IllegalArgumentException("changes." + key);
        }
    }

    /** 一格的单独设置；键见 {@link #CELLS} */
    public static void checkCell(JsonObject cell) {
        for (var e : cell.entrySet()) {
            String key = e.getKey();
            if (key.endsWith(".enabled") && CELL_SWITCHES.contains(key.substring(0, key.length() - ".enabled".length()))
                    && e.getValue() instanceof JsonPrimitive p && p.isBoolean()) continue;
            if (List.of(CHANCE, AMOUNT, WEAR).contains(key)) {
                DistJson.parse(e.getValue());
                continue;
            }
            if (key.equals(SWAP) && DistJson.isCategorical(e.getValue())
                    && Choice.parse(e.getValue()).labels().stream().allMatch(l -> item(l) != null)) {
                if (cell.has(LOOT_TABLE)) throw new IllegalArgumentException("cell.conflict:replace+lootTable");
                continue;
            }
            if (key.equals(LOOT_TABLE) && e.getValue() instanceof JsonPrimitive p && p.isString() && Identifier.tryParse(p.getAsString()) != null) {
                if (cell.has(SWAP)) throw new IllegalArgumentException("cell.conflict:replace+lootTable");
                continue;
            }
            throw new IllegalArgumentException("cell." + key);
        }
    }

    /** 这套 kit（Kits.spawnRef）各格的单独设置 {"格": {…}}；读不出的格跳过 */
    public static JsonObject cells(JsonObject root, String ref) {
        JsonObject out = new JsonObject();
        if (!(root.get(CELLS) instanceof JsonObject all) || !(all.get(ref) instanceof JsonObject kit)) return out;
        for (var e : kit.entrySet()) {
            try {
                int slot = Integer.parseInt(e.getKey());
                if (slot < 0 || slot >= Kits.SIZE || !(e.getValue() instanceof JsonObject cell) || cell.isEmpty()) continue;
                checkCell(cell);
                out.add(Integer.toString(slot), cell.deepCopy());
            } catch (RuntimeException bad) {
                io.github.noncontextual.playerecho.brain.core.ModLog.dataFailure(CELLS + "." + ref + "." + e.getKey(), bad);
            }
        }
        return out;
    }

    /** 有单格设置或绑了随机方案的 kit（spawnRef 写法，含自建） */
    public static java.util.Set<String> touched(JsonObject root) {
        var out = new java.util.LinkedHashSet<String>();
        for (String key : List.of(CELLS, KEY)) if (root.get(key) instanceof JsonObject all) out.addAll(all.keySet());
        return out;
    }

    /** 这套 kit 的单格设置和方案绑定都去掉 */
    public static void clear(JsonObject root, String ref) {
        for (String key : List.of(CELLS, KEY)) {
            if (!(root.get(key) instanceof JsonObject all)) continue;
            all.remove(ref);
            if (all.isEmpty()) root.remove(key);
        }
    }

    /** 写这套 kit 的单格设置；空格上的设置不存，全空则删掉这一项 */
    public static void putCells(JsonObject root, String ref, JsonObject cells, List<ItemStack> items) {
        JsonObject all = root.get(CELLS) instanceof JsonObject saved ? saved : new JsonObject();
        JsonObject kept = new JsonObject();
        for (var e : cells.entrySet()) {
            int slot = Integer.parseInt(e.getKey());
            if (slot < items.size() && !items.get(slot).isEmpty() && !e.getValue().getAsJsonObject().isEmpty()) kept.add(e.getKey(), e.getValue().deepCopy());
        }
        if (kept.isEmpty()) all.remove(ref);
        else all.add(ref, kept);
        if (all.isEmpty()) root.remove(CELLS);
        else root.add(CELLS, all);
    }

    /** 细项开关缺省为开 */
    static boolean allows(JsonObject changes, String path) {
        return !(changes.get(path + ".enabled") instanceof JsonPrimitive p && p.isBoolean() && !p.getAsBoolean());
    }

    private static Dist parameter(JsonObject changes, String key, Dist fallback) {
        return changes.has(key) ? DistJson.parse(changes.get(key)) : fallback;
    }

    private static Choice choice(JsonObject changes, String key, Choice fallback) {
        return changes.has(key) ? Choice.parse(changes.get(key)) : fallback;
    }

    private static Table parameters(JsonObject changes) {
        Table t = table();
        Map<Category, Choice> replace = new LinkedHashMap<>();
        for (Category c : Category.values()) {
            String key = "replace." + c.name().toLowerCase(Locale.ROOT);
            if (allows(changes, key)) replace.put(c, choice(changes, key, t.replace().get(c)));
        }
        return new Table(replace, parameter(changes, "replace.dye.chance", t.dye()), parameter(changes, "replace.trim.chance", t.trim()),
                parameter(changes, "junk.pieces", t.junkPieces()), choice(changes, "junk.kinds", t.junkKinds()), parameter(changes, "junk.count", t.junkCount()),
                parameter(changes, "enchant.chance", t.enchantChance()), parameter(changes, "enchant.level", t.enchantLevel()),
                parameter(changes, "durability.left", t.durability()), parameter(changes, "count.factor", t.count()));
    }

    // ---------------- 出生时抽一次 ----------------

    /** ref = Kits.spawnRef / 兵身上的 kit id；没开 = 原样返回。原版接口（附魔台、纹饰）要的随机源由 rng 起种 */
    public static List<ItemStack> apply(MinecraftServer server, java.util.UUID owner, String ref, List<ItemStack> items, Rng rng) {
        JsonObject root = WorldState.players().read(owner);
        return apply(server, changes(root, ref), cells(root, ref), Set.of(), items, rng);
    }

    /** 直接按方案差异、单格规则与锁定格位执行一次出生随机化（供协议冻结与单测复用） */
    public static List<ItemStack> apply(MinecraftServer server, JsonObject changes, JsonObject cells, Set<Integer> fixed, List<ItemStack> items, Rng rng) {
        Set<Step> steps = enabled(changes);
        if (steps.isEmpty() && (cells == null || cells.isEmpty()) || items == null) return items;
        Set<Integer> locked = fixed == null ? Set.of() : fixed;
        RandomSource random = RandomSource.create(rng.nextLong());
        Table t = parameters(changes);
        List<ItemStack> out = new ArrayList<>(items.size());
        for (ItemStack s : items) out.add(s.copy());
        JsonObject[] own = new JsonObject[out.size()];
        if (cells != null) for (var e : cells.entrySet()) if (Integer.parseInt(e.getKey()) < own.length) own[Integer.parseInt(e.getKey())] = e.getValue().getAsJsonObject();
        presence(out, own, locked, rng);
        boolean keepLook = flag(changes, KEEP_LOOK), coherent = flag(changes, COHERENT);
        replace(server, t, out, own, locked, rng, random, steps.contains(Step.REPLACE), allows(changes, "replace.dye.chance"), allows(changes, "replace.trim.chance"), keepLook, coherent);
        if (steps.contains(Step.JUNK) && allows(changes, "junk.pieces") && allows(changes, "junk.kinds")) junk(t, out, locked, rng, allows(changes, "junk.count"));
        if (steps.contains(Step.ENCHANT) && allows(changes, "enchant.chance")) enchant(server, t, out, own, locked, rng, random, allows(changes, "enchant.level"));
        durability(t, out, own, locked, rng, steps.contains(Step.DURABILITY) && allows(changes, "durability.left"));
        if (steps.contains(Step.COUNT) && allows(changes, "count.factor")) count(t, out, own, locked, rng);
        return out;
    }

    private static boolean flag(JsonObject changes, String key) {
        return changes != null && changes.get(key) instanceof JsonPrimitive p && p.isBoolean() && p.getAsBoolean();
    }

    /** 本格是否参与方案的某一步（单格开关同细项开关，缺省开） */
    private static boolean joins(JsonObject cell, String path) {
        return cell == null || allows(cell, path);
    }

    /** 单格的出现概率与数量，先于方案各步 */
    private static void presence(List<ItemStack> items, JsonObject[] own, Set<Integer> locked, Rng rng) {
        for (int i = 0; i < items.size(); i++) {
            if (locked.contains(i)) continue;
            ItemStack s = items.get(i);
            JsonObject cell = own[i];
            if (cell == null || s.isEmpty()) continue;
            if (cell.has(CHANCE) && DistJson.parse(cell.get(CHANCE)).sample(rng) < 0.5) items.set(i, ItemStack.EMPTY);
            else if (cell.has(AMOUNT)) s.setCount(Math.max(1, Math.min(s.getMaxStackSize(), (int) Math.round(DistJson.parse(cell.get(AMOUNT)).sample(rng)))));
        }
    }

    /** 这件物品属于哪一类可替换，不属于为 null */
    static Category categoryOf(Table t, String id) {
        if (ARMOR.matcher(id).matches()) return Category.ARMOR;
        if (SWORD.matcher(id).matches()) return Category.SWORD;
        if (TOOLS.matcher(id).matches()) return Category.TOOLS;
        for (Category c : List.of(Category.BLOCKS, Category.SUPPLIES))
            if (table().replace().get(c).labels().contains(id) || t.replace().containsKey(c) && t.replace().get(c).labels().contains(id)) return c;
        return null;
    }

    /** 抽到的是材质（盔甲 / 剑 / 工具）时拼回同一部位，方块 / 补给直接是物品 id */
    static String replacementId(Category c, String id, String drawn) {
        Matcher m = switch (c) {
            case ARMOR -> ARMOR.matcher(id);
            case SWORD -> SWORD.matcher(id);
            case TOOLS -> TOOLS.matcher(id);
            default -> null;
        };
        return m != null && m.matches() ? "minecraft:" + drawn + "_" + m.group(2) : drawn;
    }

    /** pecho_ui_1214 §10 权重页取样：拿着的物品在类别表 key（CHOICES）里记成哪个名字；盔甲 / 剑 / 工具只认该部位的材质前缀，null = 这一表不收 */
    public static String label(String key, Item item) {
        String id = BuiltInRegistries.ITEM.getKey(item).toString();
        Matcher m = switch (key) {
            case "replace.armor" -> ARMOR.matcher(id);
            case "replace.sword" -> SWORD.matcher(id);
            case "replace.tools" -> TOOLS.matcher(id);
            default -> null;
        };
        if (m != null) return m.matches() ? m.group(1) : null;
        boolean ok = switch (key) {
            case "replace.blocks" -> item instanceof net.minecraft.world.item.BlockItem;
            case "replace.supplies" -> item.components().has(DataComponents.FOOD);
            case "junk.kinds" -> item != Items.AIR;
            default -> throw new IllegalArgumentException(key);
        };
        return ok ? id : null;
    }

    /** 类别名的展示物品 id：材质拼回一个部位，方块、补给、杂物就是物品 id */
    public static String iconId(String key, String label) {
        return switch (key) {
            case "replace.armor" -> "minecraft:" + label + "_chestplate";
            case "replace.sword" -> "minecraft:" + label + "_sword";
            case "replace.tools" -> "minecraft:" + label + "_pickaxe";
            default -> label;
        };
    }

    /** 本格写了替换候选或战利品表就按本格抽（步骤关着也抽），否则方案的替换步按类别抽 */
    private static void replace(MinecraftServer server, Table t, List<ItemStack> items, JsonObject[] own, Set<Integer> locked, Rng rng, RandomSource random,
                                boolean step, boolean dye, boolean trim, boolean keepLook, boolean coherent) {
        String coherentArmor = coherent && step && t.replace().containsKey(Category.ARMOR) ? t.replace().get(Category.ARMOR).draw(rng) : null;
        for (int i = 0; i < items.size(); i++) {
            if (locked.contains(i)) continue;
            ItemStack s = items.get(i);
            JsonObject cell = own[i];
            if (cell != null && cell.has(LOOT_TABLE)) {
                ItemStack rolled = rollLootTable(server, cell.get(LOOT_TABLE).getAsString(), random);
                if (!rolled.isEmpty()) items.set(i, rolled);
                continue;
            }
            if (s.isEmpty() || !joins(cell, SWAP)) continue;
            Item to;
            Category c = null;
            if (cell != null && cell.has(SWAP)) to = item(Choice.parse(cell.get(SWAP)).draw(rng));
            else {
                String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
                c = step ? categoryOf(t, id) : null;
                if (c == null || !t.replace().containsKey(c)) continue;
                String drawn = c == Category.ARMOR && coherentArmor != null ? coherentArmor : t.replace().get(c).draw(rng);
                to = item(replacementId(c, id, drawn));
            }
            if (to == null) continue;
            ItemStack next = new ItemStack(to, Math.min(s.getCount(), new ItemStack(to).getMaxStackSize()));
            if (c == Category.ARMOR) {
                if (keepLook) {
                    ArmorTrim prevTrim = s.get(DataComponents.TRIM);
                    if (prevTrim != null) next.set(DataComponents.TRIM, prevTrim);
                    DyedItemColor prevDye = s.get(DataComponents.DYED_COLOR);
                    if (prevDye != null && next.is(net.minecraft.tags.ItemTags.DYEABLE)) next.set(DataComponents.DYED_COLOR, prevDye);
                }
                if (joins(cell, TRIMS)) {
                    if (dye && next.is(net.minecraft.tags.ItemTags.DYEABLE) && next.get(DataComponents.DYED_COLOR) == null && t.dye().sample(rng) >= 0.5)
                        next.set(DataComponents.DYED_COLOR, new DyedItemColor(rng.nextInt(0x1000000)));
                    if (trim && next.get(DataComponents.TRIM) == null && server != null && t.trim().sample(rng) >= 0.5) trim(server, next, random);
                }
            }
            items.set(i, next);
        }
    }

    static ItemStack rollLootTable(MinecraftServer server, String tableId, RandomSource random) {
        if (server == null) return ItemStack.EMPTY;
        Identifier id = Identifier.tryParse(tableId);
        if (id == null) return ItemStack.EMPTY;
        var key = net.minecraft.resources.ResourceKey.create(Registries.LOOT_TABLE, id);
        var loot = server.reloadableRegistries().getLootTable(key);
        var level = server.overworld();
        if (level == null) return ItemStack.EMPTY;
        var params = new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
                .create(net.minecraft.world.level.storage.loot.parameters.LootContextParamSets.EMPTY);
        List<ItemStack> rolled = loot.getRandomItems(params, random.nextLong());
        return rolled.isEmpty() ? ItemStack.EMPTY : rolled.getFirst().copy();
    }

    private static void trim(MinecraftServer server, ItemStack s, RandomSource random) {
        Registry<TrimMaterial> mats = server.registryAccess().lookupOrThrow(Registries.TRIM_MATERIAL);
        Registry<TrimPattern> pats = server.registryAccess().lookupOrThrow(Registries.TRIM_PATTERN);
        var m = mats.getRandom(random);
        var p = pats.getRandom(random);
        if (m.isPresent() && p.isPresent()) s.set(DataComponents.TRIM, new ArmorTrim(m.get(), p.get()));
    }

    private static void junk(Table t, List<ItemStack> items, Set<Integer> locked, Rng rng, boolean count) {
        List<Integer> free = new ArrayList<>();
        for (int i = 9; i < 36 && i < items.size(); i++) if (!locked.contains(i) && items.get(i).isEmpty()) free.add(i);
        int room = free.size() - Snapshot.InventoryView.RESERVE;
        int n = Math.min(room, (int) Math.round(t.junkPieces().sample(rng)));
        for (int k = 0; k < n; k++) {
            Item it = item(t.junkKinds().draw(rng));
            if (it == null) continue;
            int max = new ItemStack(it).getMaxStackSize();
            int amount = count ? Math.max(1, Math.min(max, (int) Math.round(t.junkCount().sample(rng)))) : 1;
            items.set(free.remove(rng.nextInt(free.size())), new ItemStack(it, amount));
        }
    }

    private static void enchant(MinecraftServer server, Table t, List<ItemStack> items, JsonObject[] own, Set<Integer> locked, Rng rng, RandomSource random, boolean leveled) {
        if (server == null) return;
        for (int i = 0; i < items.size(); i++) {
            if (locked.contains(i)) continue;
            ItemStack s = items.get(i);
            if (s.isEmpty() || s.isEnchanted() || !s.isEnchantable() || s.is(Items.BOOK) || !joins(own[i], ENCHANTS)) continue;
            if (t.enchantChance().sample(rng) < 0.5) continue;
            int level = leveled ? Math.max(1, Math.min(30, (int) Math.round(t.enchantLevel().sample(rng)))) : 1;
            items.set(i, EnchantmentHelper.enchantItem(random, s, level, server.registryAccess(), Optional.empty()));
        }
    }

    /** 本格写了剩余耐久就按本格抽（步骤关着也抽），否则看方案的耐久步 */
    private static void durability(Table t, List<ItemStack> items, JsonObject[] own, Set<Integer> locked, Rng rng, boolean step) {
        for (int i = 0; i < items.size(); i++) {
            if (locked.contains(i)) continue;
            ItemStack s = items.get(i);
            Dist left = own[i] != null && own[i].has(WEAR) ? DistJson.parse(own[i].get(WEAR)) : step ? t.durability() : null;
            if (s.isEmpty() || !s.isDamageableItem() || left == null) continue;
            int max = s.getMaxDamage();
            double ratio = Math.max(0, Math.min(1, left.sample(rng)));
            s.setDamageValue(Math.min(max - 1, (int) Math.round((1 - ratio) * max)));
        }
    }

    /** 本格自己定了数量的不再乘倍率 */
    private static void count(Table t, List<ItemStack> items, JsonObject[] own, Set<Integer> locked, Rng rng) {
        for (int i = 0; i < items.size(); i++) {
            if (locked.contains(i)) continue;
            ItemStack s = items.get(i);
            if (s.isEmpty() || s.getMaxStackSize() <= 1 || own[i] != null && own[i].has(AMOUNT)) continue;
            s.setCount(Math.max(1, Math.min(s.getMaxStackSize(), (int) Math.round(s.getCount() * t.count().sample(rng)))));
        }
    }

    static Item item(String id) {
        Identifier key = Identifier.tryParse(id);
        return key != null && BuiltInRegistries.ITEM.containsKey(key) ? BuiltInRegistries.ITEM.getValue(key) : null;
    }
}
