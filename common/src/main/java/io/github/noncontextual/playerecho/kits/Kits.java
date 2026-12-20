package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.JoinNoticeStore;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 可编辑的 kit，存在玩家分区的 kits。一套 kit = 41 格：
 * 0-35 背包（0-8 快捷栏），36-39 头胸腿脚，40 副手。领取时先清空背包再按 kit 填满。
 * 另有可选的末影箱 27 格（ender，单独存）：设过的 kit 领取时整箱替换玩家末影箱，没设（null）不动末影箱。
 * 内置 kit 默认背包都加 16 个末影箱（主区第一个空格）；默认末影箱只有角色 kit 设（JSON 的 enderchest.N 行，剧情旧物），其余不设。
 *
 * 先是内置 kit：SpokeIsHere（NULL 首领）（第 1 套，领取时现发唯一图腾；另一个首领版本 JamatoP（NULL 首领）在势力 kit 里）、NULL 士兵 / 将军 / 指挥官、_slicee 重锤手、LawFight 地图预设（默认现读 kit 箱子，仅该存档）、
 * 地图角色（命令方块提取）；再是自建 kit（存在 kits）。内置 kit 默认内容每次现生成，可以编辑：改过的按内置 id 存进
 * kitOverrides（KitStore，背包、末影箱两段各自存），恢复默认 = 删掉背包那段；内置 kit 不能改名、删除。Bot 出生时冻结所选 kit 的生效内容（effective）。
 * 每套 kit 带 kitClass（sword / axe / mace / spear / crystal / anchor，docs/SKILLS.md §10.1），决定兵用哪组技能；
 * 内置 kit 按物品推断，自建 kit 存进存档，物品改了重新推断。
 */
public final class Kits {
    public static final int SIZE = 41;
    public static final int ENDER_SIZE = 27;
    static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    /**
     * builtin：内置 kit 的 id（不能改名、删除），自建的为空；edited：内置 kit 被改过（用的是存档里的覆盖）；
     * ender：末影箱 27 格，null = 没设（领取时不动末影箱）；no：自建 kit 存档里的编号（自建 #no，删除不回收），内置 kit 为 0
     */
    public record Kit(String name, List<ItemStack> items, List<ItemStack> ender, String builtin, String kitClass, boolean edited, int no, String iconId) {
        public Kit(String name, List<ItemStack> items, List<ItemStack> ender, String builtin, String kitClass, boolean edited) {
            this(name, items, ender, builtin, kitClass, edited, 0, null);
        }

        public boolean isBuiltin() {
            return builtin != null;
        }

        public boolean isPack() {
            return isBuiltin() && KitPacks.packIds().contains(builtin);
        }

        /** 面板图标：内置 kit 用 builtinIcon（角色的头、旗帜盾或标志物），自建 kit 用设过的图标（setIcon），没设用第一件物品 */
        public ItemStack icon(MinecraftServer server) {
            ItemStack icon = troopId(builtin) ? KitIcons.kitPreview(items) : null;
            if (icon == null && builtin != null) icon = KitIcons.builtinIcon(server, builtin);
            if (icon == null && builtin == null) icon = KitIcons.customIcon(iconId);
            if (icon == null) {
                icon = new ItemStack(Items.CHEST);
                for (ItemStack s : items) {
                    if (s.isEmpty()) continue;
                    icon = new ItemStack(s.getItem());
                    break;
                }
            }
            return KitIcons.panelIcon(icon);
        }
    }

    /** 只有明确登记的非人物兵种采用实装图标；未知类别不沿用 label 的默认兵种兜底。 */
    public static boolean troopId(String id) {
        return id != null && KitIcons.person(id) == null && BuiltinKits.row(id) != null && builtinLabel(id).category() == Category.TROOP;
    }

    /** 全部内置 kit 的 id */
    public static List<String> allBuiltinIds() {
        return new ArrayList<>(BuiltinKits.rows().keySet());
    }

    /** MCTiers 标准 kit（mctiers:*，docs/design/pvp_skills_0806.md §2）：照标准原样，不走末地石封顶、补药、角色补给与末影箱 */
    public static boolean isTier(String id) {
        return id != null && id.startsWith(TIER_PREFIX);
    }

    public static final String TIER_PREFIX = KitIds.MCTIERS;

    Kits() {}

    // ---------------- 存取 ----------------

    public static DynamicOps<JsonElement> ops(MinecraftServer server) {
        return server.registryAccess().createSerializationContext(JsonOps.INSTANCE);
    }

    private static List<ItemStack> decode(MinecraftServer server, List<JsonElement> raw, int size, String key) {
        if (raw == null) return null;
        List<ItemStack> items = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            JsonElement it = i < raw.size() ? raw.get(i) : JsonNull.INSTANCE;
            int slot = i;
            items.add(it == null || it.isJsonNull() ? ItemStack.EMPTY
                    : ItemStack.CODEC.parse(ops(server), it).resultOrPartial(error ->
                            ModLog.dataFailure(key + "." + slot, new IllegalArgumentException(error))).orElse(ItemStack.EMPTY));
        }
        return items;
    }

    public static JsonArray savedStacks(MinecraftServer server, List<ItemStack> stacks) {
        var result = new JsonArray();
        encode(server, stacks).forEach(result::add);
        return result;
    }

    public static List<ItemStack> restoreStacks(MinecraftServer server, JsonArray stacks) {
        return stacks == null ? null : decode(server, stacks.asList(), stacks.size(), "loadout");
    }

    static List<JsonElement> encode(MinecraftServer server, List<ItemStack> items) {
        if (items == null) return null;
        List<JsonElement> out = new ArrayList<>(items.size());
        for (ItemStack s : items) out.add(s.isEmpty() ? JsonNull.INSTANCE : ItemStack.CODEC.encodeStart(ops(server), s).getOrThrow());
        return out;
    }

    /**
     * 全部 kit：先是内置 kit（首领 → NULL 军衔 → 人物 kit → 势力 kit），默认内容每次现生成、改过的用存档里的覆盖；
     * 再是存档里自建的 kit。面板第 n 格 / 指令编号 n = 下标 n-1。
     */
    public static List<Kit> list(MinecraftServer server) {
        return list(server, null);
    }

    public static List<Kit> list(MinecraftServer server, UUID owner) {
        return listing(server, owner, id -> true).kits();
    }

    public record Listing(List<Kit> kits, List<CorruptCustom> corrupt) {}

    public static final class CorruptCustom {
        final int index;
        final String key;
        final JsonElement snapshot;

        private CorruptCustom(int index, String key, JsonElement row) {
            this.index = index;
            this.key = key;
            this.snapshot = row.deepCopy();
        }

        public String key() { return key; }

        public boolean sameRow(CorruptCustom other) {
            return other != null && index == other.index && snapshot.equals(other.snapshot);
        }
    }

    public static Listing listing(MinecraftServer server, UUID owner, java.util.function.Predicate<String> include) {
        List<Kit> out = new ArrayList<>();
        JsonObject root = WorldState.players().read(owner);
        String language = Header.language(owner);
        for (String id : builtinIds(server)) {
            if (!include.test(id)) continue;
            Kit kit = builtinEntry(server, id, root, language);
            if (kit != null) out.add(kit);
        }
        return new Listing(out, customKits(server, root, out));
    }

    private static List<CorruptCustom> customKits(MinecraftServer server, JsonObject root, List<Kit> out) {
        List<CorruptCustom> corrupt = new ArrayList<>();
        if (!(root.get("kits") instanceof JsonArray rows)) {
            if (root.has("kits")) ModLog.dataFailure("kits", new IllegalArgumentException("expected an array"));
            return corrupt;
        }
        Set<Integer> numbers = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            JsonElement raw = rows.get(i);
            int no = raw instanceof JsonObject row ? KitStore.customNumber(row.get(KitStore.NO)) : 0;
            boolean duplicate = no > 0 && !numbers.add(no);
            String key = no == 0 || duplicate ? "kits[" + i + "]" : "kits." + no;
            Kit kit = null;
            if (duplicate) {
                ModLog.dataFailure(key, new IllegalArgumentException("duplicate custom kit number " + no));
            } else kit = readCustom(server, raw, no, key);
            if (kit == null) corrupt.add(new CorruptCustom(i, key, raw));
            else out.add(kit);
        }
        return corrupt;
    }

    private static Kit readCustom(MinecraftServer server, JsonElement raw, int no, String key) {
        try {
            if (!(raw instanceof JsonObject row)) throw new IllegalArgumentException("expected an object");
            if (no == 0) throw new IllegalArgumentException("invalid custom kit number");
            return decodeCustom(server, row, no);
        } catch (IllegalArgumentException e) {
            ModLog.dataFailure(key, e);
            return null;
        }
    }

    private static Kit decodeCustom(MinecraftServer server, JsonObject row, int no) {
        if (!(row.get("name") instanceof JsonPrimitive name) || !name.isString())
            throw new IllegalArgumentException("invalid name");
        JsonElement kind = row.get("kitClass");
        if (kind != null && (!(kind instanceof JsonPrimitive p) || !p.isString()))
            throw new IllegalArgumentException("invalid kitClass");
        List<ItemStack> items = decodeCustomSection(server, row, KitStore.ITEMS, SIZE);
        List<ItemStack> ender = row.has(KitStore.ENDER) ? decodeCustomSection(server, row, KitStore.ENDER, ENDER_SIZE) : null;
        return new Kit(name.getAsString(), items, ender, null, kind == null ? KitIssue.kitClass(items) : kind.getAsString(), false, no, row.has(KitIcons.ICON) ? row.get(KitIcons.ICON).getAsString() : null);
    }

    private static List<ItemStack> decodeCustomSection(MinecraftServer server, JsonObject row, String field, int size) {
        if (!(row.get(field) instanceof JsonArray array)) throw new IllegalArgumentException("invalid " + field);
        var ops = ops(server);
        List<ItemStack> items = new ArrayList<>(size);
        for (int i = 0; i < Math.max(size, array.size()); i++) {
            JsonElement raw = i < array.size() ? array.get(i) : JsonNull.INSTANCE;
            int slot = i;
            ItemStack item = raw.isJsonNull() ? ItemStack.EMPTY : ItemStack.CODEC.parse(ops, raw)
                    .getOrThrow(error -> new IllegalArgumentException(field + "." + slot + ": " + error));
            if (i < size) items.add(item);
        }
        return items;
    }

    public static Kit builtinEntry(MinecraftServer server, String id, JsonObject root) {
        return builtinEntry(server, id, root, null);
    }

    private static Kit builtinEntry(MinecraftServer server, String id, JsonObject root, String language) {
        var pack = KitPacks.pack(id);
        if (pack != null) {
            var items = pack.preview(server, KitPacks.packRef(id));
            return new Kit(pack.def().header().name(language), items, pack.ender(), KitPacks.packId(id), KitIssue.kitClass(items), false);
        }
        List<ItemStack> items = effective(server, id, root);
        return items == null ? null : new Kit(builtinName(id, language), items, effectiveEnder(server, id, root),
                id, KitIssue.kitClass(items), KitStore.edited(root, id));
    }

    static final String CUSTOM_REF = "custom:";

    public static String spawnRef(Kit kit) {
        return kit.isBuiltin() ? kit.builtin() : CUSTOM_REF + kit.no();
    }

    public static Kit spawnKit(MinecraftServer server, String id, UUID owner) {
        JsonObject root = WorldState.players().read(owner);
        if (!id.startsWith(CUSTOM_REF)) return builtinEntry(server, id, root, Header.language(owner));
        return custom(server, root, id);
    }

    static Kit custom(MinecraftServer server, JsonObject root, String id) {
        if (!(root.get("kits") instanceof JsonArray rows)) return null;
        int no = KitStore.customNumber(new JsonPrimitive(id.substring(CUSTOM_REF.length())));
        int index = KitStore.rowIndex(rows, no);
        if (index < 0) return null;
        Kit kit = readCustom(server, rows.get(index), no, "kits." + no);
        return kit;
    }

    public static String eraProblem(MinecraftServer server, String id) {
        return BuiltinKits.row(id) != null && BuiltinKits.entry(server, id) == null ? "有物品解析失败" : null;
    }

    /** 从 VexBot 导入的人物时期 */
    public static boolean imported(String id) {
        var row = BuiltinKits.row(id);
        return row != null && row.source() != null && row.source().startsWith(BuiltinKits.IMPORTED);
    }

    public static ItemStack eraIcon(MinecraftServer server, Kit kit) {
        if (imported(kit.builtin()) && BuiltinKits.row(kit.builtin()).def().icon() != null)
            return KitIcons.panelIcon(PackKits.stack(server, BuiltinKits.row(kit.builtin()).def().icon(), "$.icon"));
        if (kit.items().size() > 37) {
            ItemStack chest = kit.items().get(37);
            if (!chest.isEmpty()) return KitIcons.panelIcon(chest.copyWithCount(1));
        }
        ItemStack first = kit.items().getFirst();
        return first.isEmpty() ? new ItemStack(Items.CHEST) : KitIcons.panelIcon(first.copyWithCount(1));
    }

    /** 内置 kit 生效中的内容：改过用覆盖，否则默认；没有这套返回 null */
    public static List<ItemStack> effective(MinecraftServer server, String id) {
        return effective(server, id, new JsonObject());
    }

    public static List<ItemStack> effective(MinecraftServer server, String id, JsonObject root) {
        var pack = KitPacks.pack(id);
        if (pack != null) return pack.items();
        if (id != null && id.startsWith(CUSTOM_REF)) {
            Kit kit = custom(server, root, id);
            return kit == null ? null : kit.items();
        }
        List<ItemStack> override = decode(server, KitStore.override(root, id, SIZE), SIZE, "kitOverrides." + id + ".items");
        return override != null && !KitIssue.isTokenOnlyKit(id) ? override : builtinDefault(server, id);
    }

    public static List<ItemStack> effectiveEnder(MinecraftServer server, String id, JsonObject root) {
        var pack = KitPacks.pack(id);
        if (pack != null) return pack.ender();
        if (id != null && id.startsWith(CUSTOM_REF)) {
            Kit kit = custom(server, root, id);
            return kit == null ? null : kit.ender();
        }
        List<ItemStack> override = decode(server, KitStore.ender(root, id, ENDER_SIZE), ENDER_SIZE,
                "kitOverrides." + id + "." + KitStore.ENDER);
        return override != null && !KitIssue.isTokenOnlyKit(id) ? override : builtinEnder(server, id);
    }

    public static List<ItemStack> builtinEnder(MinecraftServer server, String id) {
        var kit = defaults(server, id);
        return kit == null ? null : kit.ender();
    }

    /** 这套 kit 不看存档覆盖的内容：数据包 kit 或内置文件 */
    private static PackKits.Entry defaults(MinecraftServer server, String id) {
        var pack = KitPacks.pack(id);
        return pack != null ? pack : BuiltinKits.entry(server, id);
    }

    /** 末影箱里算进 kit 目标量的补给（主包放不下的那份，作者 11-17），kits/index.json 的 supply；没有为空表 */
    public static List<ItemStack> enderSupply(MinecraftServer server, String id) {
        return BuiltinKits.supply(server, id);
    }

    static void writeCustom(MinecraftServer server, JsonObject root, Kit kit) {
        if (!root.has("kits")) root.add("kits", new JsonArray());
        JsonArray rows = root.getAsJsonArray("kits");
        int index = KitStore.rowIndex(rows, kit.no());
        JsonObject row = index < 0 ? new JsonObject() : rows.get(index).getAsJsonObject().deepCopy();
        row.addProperty("name", kit.name());
        row.addProperty(KitStore.NO, kit.no());
        row.addProperty("kitClass", kit.kitClass());
        KitStore.putSection(row, KitStore.ITEMS, encode(server, kit.items()));
        KitStore.putSection(row, KitStore.ENDER, encode(server, kit.ender()));
        if (index < 0) rows.add(row);
        else rows.set(index, row);
    }

    public static List<String> builtinIds(MinecraftServer server) {
        var ids = new ArrayList<>(allBuiltinIds());
        ids.addAll(KitPacks.packIds());
        return ids;
    }

    public static String builtinName(String id) {
        return builtinName(id, null);
    }

    public static String builtinName(String id, String language) {
        var pack = KitPacks.pack(id);
        if (pack != null) return pack.def().header().name(language);
        if (KitPacks.DEV_LEADER.equals(id)) return "Totem of Dev";
        var row = BuiltinKits.row(id);
        return row == null ? familyName(id, language) : row.def().header().name(language);
    }

    /** 折叠后的家族键（person:4Blaze、troop:null_soldier）不是一套 kit，名字取它的默认套；都不是原样 */
    private static String familyName(String id, String language) {
        String base = KitFamilies.defaultKit(id);
        return base.equals(id) ? id : builtinName(base, language);
    }

    /**
     * kit 内容之上按格位多放物品（UnitSpec.addItems，design/faction_templates.md §2.1）：那一格空着就放进去，占着就放主包 / 快捷栏第一个空格，
     * 都满了不放、记日志。返回新列表，不改 items
     */
    public static List<ItemStack> withAddItems(MinecraftServer server, List<ItemStack> items, JsonObject adds, String where) {
        if (items == null || adds == null) return items;
        List<ItemStack> out = new ArrayList<>(items);
        for (var e : adds.entrySet()) {
            ItemStack stack;
            try {
                stack = PackKits.stack(server, e.getValue().getAsJsonObject(), "$");
            } catch (RuntimeException bad) {
                ModLog.dataFailure(where + ".addItems." + e.getKey(), bad);
                continue;
            }
            int slot = Integer.parseInt(e.getKey());
            if (slot >= out.size() || !out.get(slot).isEmpty()) {
                slot = -1;
                for (int i = 0; i < Math.min(36, out.size()) && slot < 0; i++) if (out.get((i + 9) % 36).isEmpty()) slot = (i + 9) % 36;
            }
            if (slot < 0) ModLog.LOG.warn("{}.addItems.{}：kit 没有空格，没放", where, e.getKey());
            else out.set(slot, stack);
        }
        return out;
    }

    /** 内置 kit 的默认内容（kits/ 下的文件原样，改内容就改那个文件） */
    public static List<ItemStack> builtinDefault(MinecraftServer server, String id) {
        if (KitPacks.DEV_LEADER.equals(id)) return empty();
        var kit = defaults(server, id);
        return kit == null ? null : kit.items();
    }

    /** kit 列表的类别（显示顺序即枚举顺序） */
    public enum Category {
        // PvP = MCTiers 标准 kit（作者 11-05 新增类别；命令里类别名不能带空格，所以不写「PvP tier」）
        LEADER("领袖"), TROOP("兵种"), FREAK("陌生人与怪胎"), PERSON("人物"), TIER("PvP"), CUSTOM("自建");

        public final String label;

        Category(String label) {
            this.label = label;
        }

        public static Category of(String key) {
            return switch (key) {
                case "leader" -> LEADER;
                case "troop" -> TROOP;
                case "freak" -> FREAK;
                case "person" -> PERSON;
                case "tier" -> TIER;
                default -> CUSTOM;
            };
        }
    }

    /** note = 一行注（TODO 4z3c：身份 / 时期 / 定位；列表悬停第一行、领取回执里名字后面）；内置 kit 都有，自建 kit 为 null */
    public record Label(Category category, String faction, String note) {
        public Label(Category category, String faction) {
            this(category, faction, null);
        }
    }

    /** kit 列表里的类别与阵营：内置 kit 查 kits/index.json（没登记的按"兵种 / 未标"），自建 kit 是"自建 / 玩家" */
    public static Label label(Kit k) {
        if (!k.isBuiltin()) return new Label(Category.CUSTOM, "玩家");
        return builtinLabel(k.builtin());
    }

    public static Map<String, Integer> auxiliarySquads() {
        Map<String, Integer> out = new LinkedHashMap<>();
        BuiltinKits.rows().forEach((id, row) -> { if (row.squad() > 0) out.put(id, row.squad()); });
        return out;
    }

    public static Label builtinLabel(String id) {
        if (KitPacks.DEV_LEADER.equals(id)) return new Label(Category.LEADER, "无");
        var row = BuiltinKits.row(id);
        return row == null ? new Label(Category.TROOP, "未标") : new Label(Category.of(row.category()), FactionDefs.name(row.faction()), row.note());
    }

    /** kit 的时期（kits/index.json 的 period，原样，如「JamatoP 时期」）；没写为 null。note 只是职务说明，不再当时期用（作者 11-20） */
    public static String period(Kit k) {
        if (!k.isBuiltin()) return null;
        return builtinPeriod(k.builtin());
    }

    static String builtinPeriod(String kit) {
        var row = BuiltinKits.row(kit);
        return row == null ? null : row.def().era();
    }

    /** 给人看的时期：period 去掉尾部「时期」二字。没有为 null。时期都在同一条剧情时间线上，阵营的时期名（SpokeIsHere 等）也是其中一段（作者 11-20） */
    public static String periodText(String kit) {
        return trimPeriod(builtinPeriod(kit));
    }

    private static String trimPeriod(String p) {
        if (p == null || p.isBlank()) return null;
        p = p.strip();
        return p.endsWith("时期") ? p.substring(0, p.length() - 2).strip() : p;
    }

    /** 同 ambiguous，只看内置 kit（面板上按 kit id 画卡的地方用，不用列表） */
    static boolean ambiguous(String id) {
        if (id == null) return false;
        List<String> ids = allBuiltinIds();
        if (!ids.contains(id)) return false;
        String who = KitIcons.person(id), name = builtinName(id);
        for (String o : ids)
            if (!o.equals(id) && (builtinName(o).equals(name) || who != null && who.equals(KitIcons.person(o)))) return true;
        return false;
    }

    public static final String PERIOD_LINE = "时期：";

    /** 「时期：Y」：同一人或同一兵种有多套内置 kit 时才写（领袖军生成页的人物位、编队卡）；不写为 null */
    public static String periodLine(String id) {
        String t = periodValue(id);
        return t == null ? null : PERIOD_LINE + t;
    }

    /** periodLine 的值（不带「时期：」）；不写为 null */
    public static String periodValue(String id) {
        return ambiguous(id) ? KitFamilies.period(id) : null;
    }

    // ---------------- 类别内编号（TODO 4z3，design/faction_kits.md §1.2） ----------------

    /**
     * 列表顺序：类别（领袖 → 兵种 → 怪胎 → PvP → 自建）→ 显示名（不分大小写）→ 时期 → 内置 id / 自建编号（只为稳定）；
     * only 不为 null 时只留这一类。返回 Kits.list 的下标
     */
    public static List<Integer> order(List<Kit> kits, Category only) {
        Map<String, Integer> families = new LinkedHashMap<>();
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < kits.size(); i++) {
            Kit kit = kits.get(i);
            if (!kit.isBuiltin()) {
                if (only == null || only == Category.CUSTOM) idx.add(i);
                continue;
            }
            String family = KitFamilies.family(kit.builtin());
            if (kit.builtin().equals(KitFamilies.defaultKit(family))) families.put(family, i);
            else families.putIfAbsent(family, i);
        }
        for (int i : families.values()) if (only == null || label(kits.get(i)).category() == only) idx.add(i);
        idx.sort(Comparator.<Integer>comparingInt(i -> label(kits.get(i)).category().ordinal())
                .thenComparing(i -> kits.get(i).name(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(i -> Objects.requireNonNullElse(period(kits.get(i)), ""), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(i -> kits.get(i).isBuiltin() ? kits.get(i).builtin() : "")
                .thenComparingInt(i -> kits.get(i).no()));
        return idx;
    }

    /** 类别内编号：自建 = 存档里的 no；内置 = 同类按 order 排好后的位置（1 起） */
    public static int number(List<Kit> kits, int index) {
        Kit k = kits.get(index);
        if (!k.isBuiltin()) return k.no();
        List<Integer> ordered = order(kits, label(k).category());
        String family = KitFamilies.family(k.builtin());
        for (int i = 0; i < ordered.size(); i++)
            if (family.equals(KitFamilies.family(kits.get(ordered.get(i)).builtin()))) return i + 1;
        return 0;
    }

    /** 给人看的编号「兵种 #4」（面板按钮、回执、开发者工具） */
    public static String ref(List<Kit> kits, int index) {
        return label(kits.get(index)).category().label + " #" + number(kits, index);
    }

    public record Resolved(int index, String error) {}

    /** 命令里的 kit 写法 → Kits.list 下标：类别编号与 id 先认，认不出再按自建的名字找（不分大小写） */
    public static Resolved resolve(List<Kit> kits, String text) {
        Resolved r = resolveRef(kits, text);
        if (r.index() >= 0) return r;
        List<Integer> named = named(kits, text);
        if (named.isEmpty()) return r;
        return named.size() == 1 ? new Resolved(named.get(0), null) : new Resolved(-1, "有 " + named.size() + " 套自建叫「" + text.strip() + "」，请写编号："
                + String.join("、", named.stream().map(i -> "自建 " + kits.get(i).no()).toList()));
    }

    public static List<Integer> named(List<Kit> kits, String name) {
        return java.util.stream.IntStream.range(0, kits.size()).filter(i -> !kits.get(i).isBuiltin() && name.strip().equalsIgnoreCase(kits.get(i).name())).boxed().toList();
    }

    private static Resolved resolveRef(List<Kit> kits, String text) {
        KitStore.Ref r = KitStore.parseRef(text);
        if (r == null) return new Resolved(-1, "看不懂「" + text + "」：写 <类别> <编号>（如 兵种 4、自建 3）或内置 id（如 troop:law_lawman.lettuce）");
        if (r.id() != null) {
            // 协议写法：preset:<id> = 内置，<命名空间>:<路径> 有同名数据包 kit 时指数据包（与内置重名时内置要写 preset:）
            String lower = r.id().toLowerCase(java.util.Locale.ROOT);
            String id = lower.startsWith(KitIds.PRESET) ? lower.substring(KitIds.PRESET.length()) : KitPacks.packShadows(lower) ? KitPacks.PACK + lower : r.id();
            for (String key : new String[]{id, KitIds.canonical(KitIds.Type.KIT, id.toLowerCase(java.util.Locale.ROOT))})
                for (int i = 0; i < kits.size(); i++) if (kits.get(i).isBuiltin() && kits.get(i).builtin().equalsIgnoreCase(key))
                    return new Resolved(i, null);
            return new Resolved(-1, "没有 id 为 " + r.id() + " 的内置 kit");
        }
        Category c = Category.of(r.category());
        if (c == Category.CUSTOM) {
            for (int i = 0; i < kits.size(); i++)
                if (!kits.get(i).isBuiltin() && kits.get(i).no() == r.number()) return new Resolved(i, null);
        } else {
            List<Integer> ordered = order(kits, c);
            if (r.number() <= ordered.size()) return new Resolved(ordered.get(r.number() - 1), null);
        }
        return new Resolved(-1, "没有 " + c.label + " #" + r.number());
    }

    /** 领取回执（动作栏，leader_commands §9.1）：「已领取 NULL 士兵 · JamatoP 时期」「已领取 LAW 法警」「已领取 自建 #2 我的套」 */
    public static String claimReceipt(List<Kit> kits, int index) {
        return claimReceipt(kits.get(index));
    }

    public static String claimReceipt(Kit k) {
        // 与列表按钮同写法：内置只写名字，自建带「自建 #N」
        String period = ambiguous(k.builtin()) ? period(k) : null;
        return "已领取 " + (k.isBuiltin() ? "" : "自建 #" + k.no() + " ") + k.name() + (period == null ? "" : " · " + period)
                + (k.ender() != null ? "，末影箱已替换" : "");
    }

    public interface Host {
        void retireSupplies(ServerPlayer player);
        String tokenArmy(ItemStack stack);
        boolean isRegisteredUnit(ServerPlayer player);
        boolean kitInUse(UUID owner, JsonObject root, int no);
        GameProfile personProfile(String name);
    }

    static Host host;

    public static void register(Host kitHost) {
        host = kitHost;
        Hooks.STARTED.register(server -> {
            if (JoinNoticeStore.kitsLoaded(WorldState.root(), builtinVersions(server), List.of(), Platform.I.modVersion())) WorldState.markDirty();
        });
    }

    // ---------------- 内置 kit 版本（first_principles_1104 G1 / S3-3） ----------------

    /** 各内置 kit 的现行版本，按 builtinIds 的顺序 */
    public static Map<String, Integer> builtinVersions(MinecraftServer server) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String id : builtinIds(server)) out.put(id, builtinVersion(id));
        return out;
    }

    /** 内置 kit 现行版本：kits/index.json 的 version，内容改了就加 1 */
    public static int builtinVersion(String id) {
        var row = BuiltinKits.row(id);
        return row == null ? 1 : row.version();
    }

    static String preferredEra(UUID player, String family) {
        return KitStore.preferredEra(WorldState.root(), player, family);
    }

    public static boolean rememberEra(UUID player, String family, String era) {
        JsonObject root = WorldState.root();
        if (era.equals(KitStore.preferredEra(root, player, family))) return true;
        return persist(() -> KitStore.putPreferredEra(root, player, family, era), KitStore.ERA_PREFERENCES);
    }

    static ItemStack parseItem(MinecraftServer server, String item, int count) {
        try {
            return ItemArgument.item(Commands.createValidationContext(server.registryAccess()))
                    .parse(new StringReader(item)).createItemStack(count, false);
        } catch (CommandSyntaxException | RuntimeException ex) {
            ModLog.LOG.warn("物品解析失败：{}", item);
            return new ItemStack(Items.CHEST);
        }
    }

    /** 读不出来或超过堆叠上限的内置 kit */
    public static List<String> builtinErrors(MinecraftServer server) {
        List<String> bad = new ArrayList<>();
        for (String id : allBuiltinIds()) {
            var kit = BuiltinKits.entry(server, id);
            if (kit == null) {
                bad.add(id + ": 读不出来");
                continue;
            }
            for (var list : java.util.Arrays.asList(kit.items(), kit.ender(), enderSupply(server, id)))
                if (list != null) for (ItemStack st : list) if (!st.isEmpty() && stackError(st) != null) bad.add(id + ": " + stackError(st));
        }
        return bad;
    }

    /**
     * 内置 kit 物品的堆叠检查（AC-KIT-9，作者 10-31）：不许带 max_stack_size（它会抬高 getMaxCount，原来的上限检查就失效），
     * 数量不超过物品原版默认上限；超出的应在数据里拆成整组放背包。自建 kit 来自真实背包，不查。null = 没问题
     */
    public static String stackError(ItemStack st) {
        if (st.getComponentsPatch().get(DataComponents.MAX_STACK_SIZE) != null) return "带 max_stack_size";
        int max = st.getItem().components().getOrDefault(DataComponents.MAX_STACK_SIZE, 1);
        return st.getCount() > max ? "数量 " + st.getCount() + " 超过原版堆叠上限 " + max : null;
    }

    /** enderchest.N → 末影箱下标，其余 -1 */
    static int enderSlot(String slot) {
        if (!slot.startsWith("enderchest.")) return -1;
        int i = Integer.parseInt(slot.substring(11));
        return i >= 0 && i < ENDER_SIZE ? i : -1;
    }

    /** 指令里的格子名 → kit 的 41 格下标 */
    static int slotIndex(String slot) {
        if (slot.startsWith("hotbar.")) return Integer.parseInt(slot.substring(7));
        if (slot.startsWith("container.")) return Integer.parseInt(slot.substring(10));
        if (slot.startsWith("inventory.")) return 9 + Integer.parseInt(slot.substring(10));
        return switch (slot) {
            case "armor.head" -> 36;
            case "armor.chest" -> 37;
            case "armor.legs" -> 38;
            case "armor.feet" -> 39;
            case "weapon.offhand" -> 40;
            case "weapon.mainhand" -> 0;
            default -> -1;
        };
    }

    public static List<ItemStack> empty() {
        List<ItemStack> l = new ArrayList<>(SIZE);
        for (int i = 0; i < SIZE; i++) l.add(ItemStack.EMPTY);
        return l;
    }

    // ---------------- 编辑 ----------------

    /** Roll back only Kit-owned fields; WorldState.save also serializes unrelated live state. */
    static boolean persist(Runnable mutation, String... keys) {
        JsonObject root = WorldState.root();
        var before = new java.util.LinkedHashMap<String, JsonElement>();
        for (String key : keys)
            before.put(key, root.has(key) ? root.get(key).deepCopy() : null);
        boolean saved = false;
        try {
            mutation.run();
            saved = WorldState.save();
            return saved;
        } finally {
            if (!saved) before.forEach((key, value) -> { if (value == null) root.remove(key); else root.add(key, value); });
        }
    }

    static boolean persist(UUID owner, java.util.function.Consumer<JsonObject> mutation) {
        return WorldState.players().edit(owner, doc -> {
            mutation.accept(doc);
            return true;
        });
    }

    /** 内置ID / 自建no是身份，列表位置只是当前视图。 */
    public static int indexOf(List<Kit> kits, Kit wanted) {
        if (wanted == null) return -1;
        for (int i = 0; i < kits.size(); i++) {
            Kit now = kits.get(i);
            if (wanted.isBuiltin() ? java.util.Objects.equals(wanted.builtin(), now.builtin()) : !now.isBuiltin() && wanted.no() == now.no()) return i;
        }
        return -1;
    }

    /** A stale listing must not silently replace inventory with contents the player has not seen. */
    public static boolean sameListing(Kit shown, Kit now) {
        return shown.name().equals(now.name()) && java.util.Objects.equals(shown.kitClass(), now.kitClass()) && shown.edited() == now.edited()
                && sameItems(shown.items(), now.items()) && sameItems(shown.ender(), now.ender());
    }

    public static boolean sameItems(List<ItemStack> a, List<ItemStack> b) {
        if (a == null || b == null) return a == b;
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!ItemStack.matches(a.get(i), b.get(i))) return false;
        return true;
    }

    /** 玩家身上全部物品（含 Totem of NULL），按 kit 的 41 格排列；编辑界面按它记物品区与玩家之间的转移 */
    public static List<ItemStack> snapshotAll(ServerPlayer p) {
        List<ItemStack> items = empty();
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) items.set(i, inv.getItem(i).copy());
        for (int i = 0; i < 4; i++) items.set(36 + i, p.getItemBySlot(ARMOR[i]).copy());
        items.set(40, p.getItemBySlot(EquipmentSlot.OFFHAND).copy());
        return items;
    }

    /** 玩家身上的装备，按 kit 的 41 格排列 */
    public static List<ItemStack> snapshot(ServerPlayer p) {
        List<ItemStack> items = empty();
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) items.set(i, KitIssue.keep(inv.getItem(i)));
        for (int i = 0; i < 4; i++) items.set(36 + i, KitIssue.keep(p.getItemBySlot(ARMOR[i])));
        items.set(40, KitIssue.keep(p.getItemBySlot(EquipmentSlot.OFFHAND)));
        return items;
    }

    /** 玩家末影箱的 27 格 */
    public static List<ItemStack> snapshotEnder(ServerPlayer p) {
        var chest = p.getEnderChestInventory();
        List<ItemStack> items = new ArrayList<>(ENDER_SIZE);
        for (int i = 0; i < ENDER_SIZE; i++) items.add(i < chest.getContainerSize() ? KitIssue.keep(chest.getItem(i)) : ItemStack.EMPTY);
        return items;
    }

    // ---------------- 发放 ----------------

}
