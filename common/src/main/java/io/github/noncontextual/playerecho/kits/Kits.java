package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.JoinNoticeStore;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.world.SkinBundle;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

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
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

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
            return isBuiltin() && packIds().contains(builtin);
        }

        /** 面板图标：内置 kit 用 builtinIcon（角色的头、旗帜盾或标志物），自建 kit 用设过的图标（setIcon），没设用第一件物品 */
        public ItemStack icon(MinecraftServer server) {
            ItemStack icon = troopId(builtin) ? kitPreview(items) : null;
            if (icon == null && builtin != null) icon = builtinIcon(server, builtin);
            if (icon == null && builtin == null) icon = customIcon(iconId);
            if (icon == null) {
                icon = new ItemStack(Items.CHEST);
                for (ItemStack s : items) {
                    if (s.isEmpty()) continue;
                    icon = new ItemStack(s.getItem());
                    break;
                }
            }
            return panelIcon(icon);
        }
    }

    /** 只有明确登记的非人物兵种采用实装图标；未知类别不沿用 label 的默认兵种兜底。 */
    public static boolean troopId(String id) {
        if (id == null || person(id) != null) return false;
        Label label = labels.get(id);
        return label != null && label.category() == Category.TROOP;
    }

    /** 复制完整组件，避免盾旗帜、胸甲纹饰在面板上丢失（顺序：花纹盾 → 纹饰胸甲 → 普通胸甲）。 */
    private static ItemStack kitPreview(List<ItemStack> items) {
        if (items == null) return null;
        for (ItemStack item : items) if (item.is(Items.SHIELD) && emblem(item)) return item.copyWithCount(1);
        ItemStack chestFallback = null;
        for (ItemStack item : items) {
            var equipment = item.get(DataComponents.EQUIPPABLE);
            if (equipment == null || equipment.slot() != EquipmentSlot.CHEST || ItemCaps.glider(item)) continue;
            if (item.get(DataComponents.TRIM) != null) return item.copyWithCount(1);
            if (chestFallback == null) chestFallback = item.copyWithCount(1);
        }
        return chestFallback;
    }

    /** Bot 默认头像回退图标：从套装中提取带花纹盾牌或纹饰胸甲，供 PanelHeads 共用。 */
    public static ItemStack gearIcon(MinecraftServer server, UUID owner, String kitRef) {
        if (server == null || kitRef == null) return null;
        String id = kitRef.startsWith("preset:") ? kitRef.substring("preset:".length()) : kitRef;
        Kit kit = spawnKit(server, id, owner);
        if (kit == null) return null;
        ItemStack gear = kitPreview(kit.items());
        return gear == null ? null : panelIcon(gear);
    }

    /** generation_1206 §2 KI1 */
    private static boolean emblem(ItemStack shield) {
        var patterns = shield.get(DataComponents.BANNER_PATTERNS);
        return patterns != null && !patterns.layers().isEmpty() || shield.get(DataComponents.BASE_COLOR) != null;
    }

    /** 说明框只留按钮的名字和操作提示：旗帜图案、底色、武器的攻击属性行、头颅的「动态」皮肤行、药水效果行不显示（只是面板按钮，kit 里真实物品的说明照原版） */
    public static ItemStack panelIcon(ItemStack icon) {
        icon.set(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT.withHidden(DataComponents.BANNER_PATTERNS, true)
                .withHidden(DataComponents.BASE_COLOR, true).withHidden(DataComponents.ATTRIBUTE_MODIFIERS, true)
                .withHidden(DataComponents.PROFILE, true).withHidden(DataComponents.TRIM, true).withHidden(DataComponents.INSTRUMENT, true)
                .withHidden(DataComponents.ENCHANTMENTS, true)
                .withHidden(DataComponents.CHARGED_PROJECTILES, true).withHidden(DataComponents.POTION_CONTENTS, true));
        return icon;
    }

    /** panel_layout_pass §3b */
    public static ItemStack unitIcon(MinecraftServer server, String rank, FactionDefs.Era era) {
        String icon = rank == null ? null : FactionDefs.troopIcon(era.faction(), rank);
        return panelIcon(icon == null ? new ItemStack(Items.SHIELD) : parseItem(server, icon, 1));
    }

    /**
     * 内置 kit 的面板图标（2026-10-26 作者：不取第一件物品）；不认识的 id 返回 null。角色 kit = 该角色的头（预下载皮肤，见 head）；
     * 领袖与人物 kit = 那名玩家的头（{@link #person}，作者 11-17「凡是领袖/玩家全部用头像」，design/faction_kits.md §6.1）；非人物兵种按生效套装取盾或装备胸甲（作者 11-18，§6.0）；
     * 其余势力 kit 的图标在 faction_kits.json 的 icon。地图预设 7 套 10-31 移除（作者「以后 kit 不再从地图读取」），图标随之删除。
     */
    public static ItemStack builtinIcon(MinecraftServer server, String id) {
        var pack = id == null ? null : packs.get(id);
        if (pack != null) return pack.icon(server);
        if (id == null) return null; // DEVICON1213
        String person = person(id);
        if (person != null) {
            return personHead(person, skinEra(id));
        }
        if (troopId(id)) {
            ItemStack gear = kitPreview(effective(server, id));
            if (gear != null) return gear;
        }
        FactionKit f = factionKits().get(id);
        if (f != null) return parseItem(server, f.icon(), 1);
        return switch (id) {
            case "null:soldier", "null:soldier.jamato" -> rankTrim(server, "chestplate", "netherite");
            case "null:general", "null:general.jamato" -> rankTrim(server, "chestplate", "redstone");
            case "null:commander", "null:commander.jamato" -> rankTrim(server, "chestplate", "quartz");
            case DEV_LEADER -> new ItemStack(Items.TOTEM_OF_UNDYING);
            default -> null;
        };
    }

    /** 这套 kit 的人用哪个时期的本地覆盖皮（皮肤表 skin_cards.json 的个体卡，G1.1）；没有为 null */
    public static String skinEra(String id) {
        if (id == null) return null;
        return io.github.noncontextual.playerecho.world.SkinCards.get().era(person(id), id);
    }

    /** 内置 kit 是哪名玩家的（列表图标用他的头，同一人多套靠时期行区分，§6.1）：char:X、势力 kit 的 head、两套写死的 NULL kit；兵种与标准 kit 为 null */
    public static String person(String id) {
        if (id == null) return null;
        if (LEADER.equals(id)) return builtinName(LEADER);
        FactionKit f = factionKits().get(id);
        if (f != null) return f.head();
        return id.startsWith(KitIds.PERSON) ? personName(id) : null;
    }

    /** person:&lt;名字&gt;[.&lt;时期 id&gt;] 的名字 */
    public static String personName(String id) {
        KitEras.Era era = KitEras.era(id);
        if (era != null) return era.family().substring(KitIds.PERSON.length());
        String n = id.substring(KitIds.PERSON.length());
        if (KitEras.families().containsKey(id)) return n;
        int dot = n.indexOf('.');
        return dot < 0 ? n : n.substring(0, dot);
    }

    /** 角色 kit（数据在角色表 characters，不在 faction_kits.json 的 kits）的角色名；不是为 null */
    public static String characterName(String id) {
        if (id == null || !id.startsWith(KitIds.PERSON) || factionKits().containsKey(id)) return null;
        String n = id.substring(KitIds.PERSON.length());
        return characters().containsKey(n) ? n : null;
    }

    /** NULL 兵种 kit（null:soldier、null:general.jamato……，数据是北方议会快照 / 生成版）的兵种键；不是为 null */
    static String nullRank(String id) {
        if (id == null || !id.startsWith("null:") || LEADER.equals(id) || factionKits().containsKey(id)) return null;
        String r = id.substring("null:".length());
        int dot = r.indexOf('.');
        return dot < 0 ? r : r.substring(0, dot);
    }

    /** JamatoP 时期的 NULL 兵种 kit（null:&lt;兵种&gt;.jamato；快照缺失时末地石换下界岩） */
    static boolean jamatoTroop(String id) {
        return nullRank(id) != null && id.endsWith(".jamato");
    }

    /** NULL 军衔图标：下界合金件 + 涌流纹饰，纹饰材料 = 军衔（wiki NULL「Hierarchy」：netherite 士兵 / redstone 将军 / quartz 指挥官） */
    private static ItemStack rankTrim(MinecraftServer server, String piece, String material) {
        return parseItem(server, "minecraft:netherite_" + piece + "[minecraft:trim={pattern:\"minecraft:flow\",material:\"minecraft:" + material + "\"}]", 1);
    }

    public static ResolvableProfile headProfile(String name) {
        GameProfile bundled = SkinBundle.get().headProfile(name);
        if (bundled != null) return ResolvableProfile.createResolved(KitFamilies.playerProfile(bundled));
        return PlayerNames.encodable(name) ? ResolvableProfile.createUnresolved(name)
                : ResolvableProfile.createResolved(KitFamilies.playerProfile(SkinBundle.placeholder(name)));
    }

    public static ItemStack playerHead(ServerPlayer player) {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE, ResolvableProfile.createResolved(player.getGameProfile()));
        return head;
    }

    public static ItemStack personHead(String name, String era) {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE, personHeadProfile(name, era));
        return head;
    }

    public static ResolvableProfile personHeadProfile(String name, String era) {
        GameProfile fixed = host == null ? null : host.personProfile(name);
        ResolvableProfile profile = fixed == null ? headProfile(name) : ResolvableProfile.createResolved(KitFamilies.playerProfile(fixed));
        return era == null ? profile : ResolvableProfile.createResolved(SkinBundle.withEra(profile.partialProfile(), era));
    }

    /** 全部内置 kit 的 id */
    public static List<String> allBuiltinIds() {
        List<String> ids = new ArrayList<>();
        ids.add(LEADER);
        ids.addAll(NULL_IDS);
        for (String c : characters().keySet()) ids.add(KitIds.PERSON + c);
        for (String id : factionKits().keySet()) if (!isTier(id)) ids.add(id);
        ids.addAll(JAMATO_IDS);   // 排在已有内置 kit 之后：已有内置 kit 的编号不变（自建 kit 后移 3）
        for (String id : factionKits().keySet()) if (isTier(id)) ids.add(id);   // MCTiers 标准 kit（作者 11-05）再往后
        Set<String> seen = new java.util.HashSet<>(ids);
        for (String id : KitEras.eras().keySet()) if (seen.add(id)) ids.add(id);   // 导入的人物时期（design/kit_eras.md §1.1）排最后
        return ids;
    }

    /** MCTiers 标准 kit（tier:*，docs/design/pvp_skills_0806.md §2）：照标准原样，不走末地石封顶、补药、角色补给与末影箱 */
    public static boolean isTier(String id) {
        return id != null && id.startsWith(TIER_PREFIX);
    }

    public static final String TIER_PREFIX = "tier:";

    private Kits() {}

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
        private final int index;
        private final String key;
        private final JsonElement snapshot;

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
        for (String id : builtinIds(server)) {
            if (!include.test(id)) continue;
            Kit kit = builtinEntry(server, id, root);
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
        return new Kit(name.getAsString(), items, ender, null, kind == null ? kitClass(items) : kind.getAsString(), false, no, row.has(ICON) ? row.get(ICON).getAsString() : null);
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
        var pack = id == null ? null : packs.get(id);
        if (pack != null) {
            var items = pack.preview(server, id);
            return new Kit(pack.def().name(), items, pack.ender(), id, kitClass(items), false);
        }
        List<ItemStack> items = effective(server, id, root);
        return items == null ? null : new Kit(builtinName(id), items, effectiveEnder(server, id, root),
                id, kitClass(items), KitStore.edited(root, id));
    }

    private static final String CUSTOM_REF = "custom:";

    public static String spawnRef(Kit kit) {
        return kit.isBuiltin() ? kit.builtin() : CUSTOM_REF + kit.no();
    }

    public static Kit spawnKit(MinecraftServer server, String id, UUID owner) {
        JsonObject root = WorldState.players().read(owner);
        if (!id.startsWith(CUSTOM_REF)) return builtinEntry(server, id, root);
        return custom(server, root, id);
    }

    private static Kit custom(MinecraftServer server, JsonObject root, String id) {
        if (!(root.get("kits") instanceof JsonArray rows)) return null;
        int no = KitStore.customNumber(new JsonPrimitive(id.substring(CUSTOM_REF.length())));
        int index = KitStore.rowIndex(rows, no);
        if (index < 0) return null;
        Kit kit = readCustom(server, rows.get(index), no, "kits." + no);
        return kit;
    }

    static boolean bossKit(String id) {
        return bossKits().containsKey(id);
    }

    public static String eraProblem(MinecraftServer server, String id) {
        return KitEras.has(id) && imported(server, id) == null ? "导入物品解析失败" : null;
    }

    public static ItemStack eraIcon(MinecraftServer server, Kit kit) {
        KitEras.Era era = KitEras.era(kit.builtin());
        if (era != null && era.icon() != null) {
            ItemStack icon = eraItem(server, era.icon(), new boolean[1]);
            if (!icon.isEmpty()) return panelIcon(icon);
        }
        if (kit.items().size() > 37) {
            ItemStack chest = kit.items().get(37);
            if (!chest.isEmpty()) return panelIcon(chest.copyWithCount(1));
        }
        ItemStack first = kit.items().getFirst();
        return first.isEmpty() ? new ItemStack(Items.CHEST) : panelIcon(first.copyWithCount(1));
    }

    /** 内置 kit 生效中的内容：改过用覆盖，否则默认；没有这套返回 null */
    public static List<ItemStack> effective(MinecraftServer server, String id) {
        return effective(server, id, new JsonObject());
    }

    public static List<ItemStack> effective(MinecraftServer server, String id, JsonObject root) {
        var pack = id == null ? null : packs.get(id);
        if (pack != null) return pack.items();
        if (id != null && id.startsWith(CUSTOM_REF)) {
            Kit kit = custom(server, root, id);
            return kit == null ? null : kit.items();
        }
        List<ItemStack> override = decode(server, KitStore.override(root, id, SIZE), SIZE, "kitOverrides." + id + ".items");
        return override != null && !isTokenOnlyKit(id) ? override : builtinDefault(server, id);
    }

    public static List<ItemStack> effectiveEnder(MinecraftServer server, String id, JsonObject root) {
        var pack = id == null ? null : packs.get(id);
        if (pack != null) return pack.ender();
        if (id != null && id.startsWith(CUSTOM_REF)) {
            Kit kit = custom(server, root, id);
            return kit == null ? null : kit.ender();
        }
        List<ItemStack> override = decode(server, KitStore.ender(root, id, ENDER_SIZE), ENDER_SIZE,
                "kitOverrides." + id + "." + KitStore.ENDER);
        return override != null && !isTokenOnlyKit(id) ? override : builtinEnder(server, id);
    }

    /**
     * 内置 kit 的默认末影箱：角色 kit、势力 kit 有 enderchest.N 行就按行填（leader:JamatoP 的两瓶神龟药水，作者 11-15）。
     * 数据里没有末影箱内容、kit 又带着末影箱的（MCTiers 标准 kit 除外），默认放一次补给的量（{@link #enderRefill}，末影箱补给用）；
     * 存档里的覆盖与末影箱页的编辑照旧压过默认（effectiveEnder）。faction_kits.json enderSupply 列的几套另把主包放不下的补给放在最前面（{@link #withEnderSupply}）
     */
    private static Map<String, JsonObject> bossKits;

    private static synchronized Map<String, JsonObject> bossKits() {
        if (bossKits != null) return bossKits;
        Map<String, JsonObject> out = new LinkedHashMap<>();
        try (InputStream in = Kits.class.getResourceAsStream("/fakesoldiers/boss_kits.json")) {
            if (in != null) {
                JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                for (var e : root.entrySet()) if (e.getValue() instanceof JsonObject o) out.put(e.getKey(), o);
            }
        } catch (Exception bad) {
            ModLog.LOG.error("boss_kits.json 读不了", bad);
        }
        return bossKits = Map.copyOf(out);
    }

    private static List<JsonElement> arrayOf(JsonObject o, String key) {
        if (o == null || !(o.get(key) instanceof JsonArray a)) return null;
        List<JsonElement> list = new ArrayList<>(a.size());
        for (JsonElement e : a) list.add(e);
        return list;
    }

    public static List<ItemStack> builtinEnder(MinecraftServer server, String id) {
        return builtinContents(server, id, true);
    }

    private static List<ItemStack> defaultEnder(MinecraftServer server, String id) {
        List<ItemStack> base = dataEnder(server, id);
        if (base != null && base.stream().anyMatch(s -> !s.isEmpty()) || id == null || isTier(id)) return base;
        List<ItemStack> items = builtinDefault(server, id);
        List<ItemStack> refill = items == null ? null : enderRefill(items);
        return refill != null ? refill : base;
    }

    /**
     * 主包放不下的补给放末影箱（作者 11-17，faction_kits.json enderSupply，docs/research/kits_vs_vexbot_1117.md）：这几样先占末影箱前面的格（按原版上限拆组），
     * 默认内容（enderchest.N 行或 enderRefill）依次放进剩下的格，放不下的记日志
     */
    private static List<ItemStack> withEnderSupply(MinecraftServer server, String id, List<ItemStack> base) {
        loadFactions();
        if (id == null || !enderSupply.containsKey(KitFill.wraith(id) ? KitFill.WRAITH : id)) return base;
        List<ItemStack> out = new ArrayList<>(enderSupply(server, id));
        if (base != null) for (ItemStack st : base) if (!st.isEmpty()) out.add(st.copy());
        if (out.size() > ENDER_SIZE) ModLog.LOG.warn("kit {} 的末影箱放不下：{} 组，多出的不放", id, out.size());
        while (out.size() > ENDER_SIZE) out.remove(out.size() - 1);
        while (out.size() < ENDER_SIZE) out.add(ItemStack.EMPTY);
        return out;
    }

    /**
     * faction_kits.json enderSupply 给这套放进末影箱的补给（按原版上限拆组）；没有为空表。补给统计把它算进 kit 数
     * （作者 11-17：主包放不下、放末影箱的那份也是 kit 目标量）
     */
    public static List<ItemStack> enderSupply(MinecraftServer server, String id) {
        loadFactions();
        List<String[]> rows = id == null ? null : enderSupply.get(KitFill.wraith(id) ? KitFill.WRAITH : id);
        if (rows == null) return List.of();
        ItemArgument parser = ItemArgument.item(Commands.createValidationContext(server.registryAccess()));
        List<ItemStack> out = new ArrayList<>();
        for (String[] row : rows) {
            try {
                ItemStack one = parser.parse(new StringReader(row[0])).createItemStack(1, false);
                for (int left = Integer.parseInt(row[1]); left > 0 && !one.isEmpty(); left -= one.getMaxStackSize()) out.add(one.copyWithCount(Math.min(left, one.getMaxStackSize())));
            } catch (CommandSyntaxException | RuntimeException ex) {
                ModLog.LOG.warn("kit {} 的末影箱补给解析失败：{}", id, row[0]);
            }
        }
        return out;
    }

    private static List<ItemStack> dataEnder(MinecraftServer server, String id) {
        FactionKit f = id == null ? null : factionKits().get(id);
        if (f != null) return f.rows().stream().noneMatch(r -> enderSlot(r[0]) >= 0) ? null : parseRows(server, id, f.rows(), true);
        String character = characterName(id);
        return character != null ? characterEnder(server, character) : null;
    }

    /**
     * 一次补给的量（restock_gates_auto_1115 §一）：kit 自己的苹果（有附魔金苹果放附魔金苹果，没有放金苹果）、珍珠、药水（kit 自己的种类，一瓶一格）、
     * 搭路方块，各照 kit 里的那几组原样复制，按这个顺序放到 27 格满为止；kit 不带末影箱或四类都没有为 null
     */
    static List<ItemStack> enderRefill(List<ItemStack> items) {
        if (items.stream().noneMatch(s -> s.is(Items.ENDER_CHEST))) return null;
        boolean enchanted = items.stream().anyMatch(ItemCaps::enchantedApple);
        List<Predicate<ItemStack>> kinds = List.of(enchanted ? ItemCaps::enchantedApple : ItemCaps::apple,
                ItemCaps::pearl, ItemCaps::potion, ItemCaps::block);
        List<ItemStack> out = new ArrayList<>(ENDER_SIZE);
        for (int i = 0; i < ENDER_SIZE; i++) out.add(ItemStack.EMPTY);
        int at = 0;
        for (var kind : kinds) for (int i = 0; i < items.size() && at < ENDER_SIZE; i++) {
            if (i >= 36 && i != 40) continue;
            ItemStack item = items.get(i);
            if (!item.isEmpty() && kind.test(item)) out.set(at++, item.copy());
        }
        return at == 0 ? null : out;
    }

    private static void writeCustom(MinecraftServer server, JsonObject root, Kit kit) {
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

    public static final String LEADER = "null:SpokeIsHere";
    /** 首领 kit 的另一个时期版本（design/faction_kits.md §3.1，作者 10-31）；数据在 faction_kits.json */
    public static final String LEADER_JAMATO = "null:JamatoP";
    public static final String SLICEE = "person:_slicee";
    /**
     * 玩家专用领袖 Kit（pecho_ui_1214 §4.2，引用 preset:dev_leader）：预设 41 格空、末影箱未设，个人装备存 kitOverrides.dev_leader；
     * 不在 allBuiltinIds 里，所以不进 Bot、配发、随机方案和分享候选，只由 Kit 目录首行与编辑页按身份读写
     */
    public static final String DEV_LEADER = "dev_leader";
    /** 假人领用的内置 kit：NULL 三军衔 + 独立重锤手 */
    static final List<String> NULL_IDS = List.of("null:soldier", "null:general", "null:commander", SLICEE);
    public static final List<String> JAMATO_IDS = FactionDefs.era("null", "jamato").kitIds();

    private static volatile Map<String, PackKits.Entry> packs = Map.of();

    public static void reloadPacks(MinecraftServer server) {
        packs = PackKits.load(server);
    }

    public static List<ItemStack> roll(MinecraftServer server, UUID owner, String id, List<ItemStack> items,
                                       io.github.noncontextual.playerecho.brain.core.Rng rng) {
        var pack = id == null ? null : packs.get(id);
        if (pack == null) return KitRandom.apply(server, owner, id, items, rng);
        var copy = new ArrayList<>(items);
        KitRoll.apply(server, pack.def().modifiers(), copy, rng);
        return copy;
    }

    /** 当前数据包的只读快照，资源重载后旧目录不再参与新查询。 */
    public static Set<String> packIds() {
        return packs.keySet();
    }

    public static List<String> builtinIds(MinecraftServer server) {
        var ids = new ArrayList<>(allBuiltinIds());
        ids.addAll(packIds());
        return ids;
    }

    public static String builtinName(String id) {
        var pack = id == null ? null : packs.get(id);
        if (pack != null) return pack.def().name();
        KitEras.Era era = KitEras.era(id);
        if (era != null && !era.key().equals(era.family())) return builtinName(era.family()) + "（" + era.period() + "）";
        return switch (id) {
            // 人物 / 领袖 kit 显示名只写昵称，身份与时期在注（TODO 4z3c，design/faction_kits.md §1.2）
            case LEADER -> "SpokeIsHere";
            case DEV_LEADER -> "Totem of Dev";
            case "null:soldier", "null:soldier.jamato" -> "NULL 士兵";
            case "null:general", "null:general.jamato" -> "NULL 将军";
            case "null:commander", "null:commander.jamato" -> "NULL 指挥官";
            case SLICEE -> "_slicee";
            default -> characterName(id) != null ? characterName(id) : factionKits().containsKey(id) ? factionKits().get(id).name()
                    : era != null && id.startsWith(KitIds.PERSON) ? id.substring(KitIds.PERSON.length()) : id;
        };
    }

    // ---------------- 导入的人物时期（kit_eras.json，design/kit_eras.md §2） ----------------

    private record Imported(List<ItemStack> items, List<ItemStack> ender) {}

    private static final Map<String, java.util.Optional<Imported>> IMPORTED = new ConcurrentHashMap<>();
    private static MinecraftServer importedFor;

    /** 解码 + KitFill.imported，按服务端缓存；有物品解析失败的整套不可领（null，§2.4） */
    private static synchronized Imported imported(MinecraftServer server, String id) {
        if (importedFor != server) {
            IMPORTED.clear();
            importedFor = server;
        }
        return IMPORTED.computeIfAbsent(id, k -> {
            KitEras.Era e = KitEras.era(k);
            boolean[] bad = {false};
            List<ItemStack> items = eraItems(server, e.items(), SIZE, bad), ender = eraItems(server, e.ender(), ENDER_SIZE, bad),
                    extra = eraItems(server, e.extra(), e.extra().size(), bad);
            if (bad[0]) {
                ModLog.LOG.warn("导入时期 {}（{}）有物品解析失败，整套不可领", k, e.source());
                return java.util.Optional.empty();
            }
            KitStacks stacks = new KitStacks(server);
            if (k.equals(KitFill.UNDERSCORE + "._________")) {
                importTool(items, extra, s -> s.is(Items.FIREWORK_ROCKET), stacks.withCount(stacks.make(KitFill.K_ROCKET), 64), 0, 9);
                importTool(items, extra, s -> s.is(Items.ELYTRA), new ItemStack(Items.ELYTRA), 0, 9);
            } else if (k.equals(FLAMEFRAGS + ".flamefrags")) {
                importTool(items, extra, WolfCannon::isRod, WolfCannon.rod(WolfCannon.DEFAULT_COUNT), 9, 36);
            }
            KitFill.imported(stacks, k, items, ender, extra);
            return java.util.Optional.of(new Imported(items, ender));
        }).orElse(null);
    }

    private static void importTool(List<ItemStack> items, List<ItemStack> extra, java.util.function.Predicate<ItemStack> type,
                                   ItemStack tool, int start, int end) {
        if (items.subList(start, end).stream().anyMatch(type)) return;
        int slot = start;
        while (slot < end && !items.get(slot).isEmpty()) slot++;
        if (slot == end) {
            slot = end - 1;
            while (slot > start && (items.get(slot).is(Items.ELYTRA) || items.get(slot).is(Items.FIREWORK_ROCKET))) slot--;
        }
        ItemStack displaced = items.set(slot, tool);
        if (!displaced.isEmpty()) extra.add(displaced);
    }

    private static List<ItemStack> copies(List<ItemStack> items) {
        List<ItemStack> out = new ArrayList<>(items.size());
        for (ItemStack s : items) out.add(s.copy());
        return out;
    }

    private static List<ItemStack> eraItems(MinecraftServer server, JsonArray raw, int size, boolean[] bad) {
        List<ItemStack> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) out.add(i < raw.size() ? eraItem(server, raw.get(i), bad) : ItemStack.EMPTY);
        return out;
    }

    /**
     * kit 内容之上按格位多放物品（UnitSpec.addItems，design/faction_templates.md §2.1）：那一格空着就放进去，占着就放主包 / 快捷栏第一个空格，
     * 都满了不放、记日志。返回新列表，不改 items
     */
    public static List<ItemStack> withAddItems(MinecraftServer server, List<ItemStack> items, JsonObject adds, String where) {
        if (items == null || adds == null) return items;
        List<ItemStack> out = new ArrayList<>(items);
        for (var e : adds.entrySet()) {
            boolean[] bad = {false};
            ItemStack stack = eraItem(server, e.getValue(), bad);
            if (bad[0] || stack.isEmpty()) {
                ModLog.dataFailure(where + ".addItems." + e.getKey(), new IllegalArgumentException("unreadable item"));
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

    /** 一格：编解码器 JSON；符号项 special（轨道炮 / 狼炮）换成我方道具；带 contents 的潜影盒逐格解码后组盒 */
    private static ItemStack eraItem(MinecraftServer server, JsonElement e, boolean[] bad) {
        if (e == null || e.isJsonNull()) return ItemStack.EMPTY;
        JsonObject o = e.getAsJsonObject();
        if (o.has("special")) {
            switch (o.get("special").getAsString()) {
                case "orbital" -> { return OrbitalCannon.rod(o.get("mode").getAsString()); }
                case "wolf_cannon" -> { return WolfCannon.rod(o.has("count") ? o.get("count").getAsInt() : WolfCannon.DEFAULT_COUNT); }
                default -> {
                    bad[0] = true;
                    return ItemStack.EMPTY;
                }
            }
        }
        JsonObject plain = o;
        if (o.has("contents")) {
            plain = o.deepCopy();
            plain.remove("contents");
        }
        var parsed = ItemStack.CODEC.parse(ops(server), plain).resultOrPartial(ModLog.LOG::warn);
        if (parsed.isEmpty()) {
            bad[0] = true;
            return ItemStack.EMPTY;
        }
        ItemStack stack = parsed.get();
        if (o.has("contents")) {
            List<ItemStack> box = new ArrayList<>(java.util.Collections.nCopies(27, ItemStack.EMPTY));
            for (JsonElement c : o.getAsJsonArray("contents")) {
                JsonObject co = c.getAsJsonObject();
                int slot = co.get("slot").getAsInt();
                if (slot >= 0 && slot < 27) box.set(slot, eraItem(server, co.get("item"), bad));
            }
            stack.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(box));
        }
        return stack;
    }

    /**
     * 内置 kit 的默认内容：首领、NULL 军衔现生成，地图预设现读 kit 箱子，角色按命令方块提取的物品字符串解析；
     * 再过追加层 {@link KitFill#pipeline}（方块封顶、缺口补件、角色补给、末影箱、增益药）；MCTiers 标准 kit（tier:*）照数据原样，只把饮用药水换喷溅（作者 11-08）
     */
    public static List<ItemStack> builtinDefault(MinecraftServer server, String id) {
        return builtinContents(server, id, false);
    }

    private static List<ItemStack> builtinContents(MinecraftServer server, String id, boolean ender) {
        var pack = id == null ? null : packs.get(id);
        if (pack != null) return ender ? pack.ender() : pack.items();
        String key = id;
        if (DEV_LEADER.equals(key)) return ender ? null : empty();
        JsonObject fixed = key == null ? null : bossKits().get(key);
        String section = ender ? "ender" : "items";
        if (fixed != null && fixed.has(section))
            return decode(server, arrayOf(fixed, section), ender ? ENDER_SIZE : SIZE, "boss_kits.json." + id + "." + section);
        if (KitEras.has(key)) {
            Imported kit = imported(server, key);
            return kit == null ? null : copies(ender ? kit.ender() : kit.items());
        }
        if (ender) return withEnderSupply(server, id, defaultEnder(server, id));
        FactionDefs.Era leaderOf = FactionDefs.leaderKitOwner(key);
        if (isTokenOnlyKit(leaderOf)) return empty();
        List<ItemStack> items = savedOrDefault(server, key);
        if (items == null) return null;
        if (isTier(key)) {
            KitFill.splash(new KitStacks(server), items);
            return items;
        }
        if (leaderOf != null && leaderOf.has(FactionDefs.Feature.HORN)) SpokeSupplies.placeHorn(items, leaderOf.faction());
        KitStacks ops = new KitStacks(server);
        KitFill.pipeline(ops, key, items, () -> wolfCannon(ops, key, items));
        return items;
    }

    public static final String WEMMBU = "person:Wemmbu", FLAMEFRAGS = "person:FlameFrags";

    /** design/orbital_wolf_cannon_1124.md */
    private static void wolfCannon(KitStacks ops, String id, List<ItemStack> items) {
        if (!FLAMEFRAGS.equals(id)) return;
        int at = KitFill.fits(ops, items, null) ? KitFill.empty(ops, items) : -1;
        for (int i = 35; at < 0 && i >= 9; i--) if (items.get(i).is(Items.TNT_MINECART)) at = i;
        if (at >= 0) items.set(at, WolfCannon.rod(WolfCannon.DEFAULT_COUNT));
    }

    private static List<ItemStack> savedOrDefault(MinecraftServer server, String id) {
        // 势力 kit 先查（null:wraith 在 faction_kits.json，不在 kit_null.json）
        if (factionKits().containsKey(id) || !SLICEE.equals(id) && nullRank(id) == null) return builtinData(server, id);
        return NullKits.data(server, id);
    }

    private static List<ItemStack> builtinData(MinecraftServer server, String id) {
        FactionKit f = factionKits().get(id);
        if (f != null) {
            List<ItemStack> items = parseRows(server, id, f.rows(), false);
            if (f.trimMaterial() != null) {
                var material = server.registryAccess().lookupOrThrow(Registries.TRIM_MATERIAL).getOrThrow(
                        ResourceKey.create(Registries.TRIM_MATERIAL, net.minecraft.resources.Identifier.parse(f.trimMaterial())));
                for (int slot = 36; slot < 40; slot++) {
                    ItemStack armor = items.get(slot);
                    ArmorTrim trim = armor.get(DataComponents.TRIM);
                    if (trim != null) armor.set(DataComponents.TRIM, new ArmorTrim(material, trim.pattern()));
                }
            }
            return items;
        }
        if (characterName(id) != null) return character(server, characterName(id));
        return null;
    }

    // ---------------- 人物 kit（char:*）：最初从地图命令方块提取，10-31 起按 wiki 剧情手工维护（design/faction_kits.md §7） ----------------

    private static Map<String, List<String[]>> characters;

    private static synchronized Map<String, List<String[]>> characters() {
        if (characters != null) return characters;
        Map<String, List<String[]>> out = new LinkedHashMap<>();
        try (InputStream in = Kits.class.getResourceAsStream("/fakesoldiers/lawfight_characters.json");
             Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            for (var e : root.entrySet()) {
                List<String[]> rows = new ArrayList<>();
                for (JsonElement row : e.getValue().getAsJsonArray()) {
                    JsonArray a = row.getAsJsonArray();
                    rows.add(new String[]{a.get(0).getAsString(), a.get(1).getAsString(), a.get(2).getAsString()});
                }
                out.put(e.getKey(), rows);
            }
        } catch (IOException | RuntimeException ex) {
            ModLog.LOG.error("读取角色 kit 失败", ex);
        }
        characters = out;
        return out;
    }

    static List<ItemStack> character(MinecraftServer server, String name) {
        return characterRows(server, name, false);
    }

    /** 角色 kit 的默认末影箱；没有 enderchest.N 行返回 null（不设） */
    static List<ItemStack> characterEnder(MinecraftServer server, String name) {
        return characterRows(server, name, true);
    }

    private static List<ItemStack> characterRows(MinecraftServer server, String name, boolean ender) {
        List<String[]> rows = characters().get(name);
        if (rows == null) return null;
        if (ender && rows.stream().noneMatch(r -> enderSlot(r[0]) >= 0)) return null;
        return parseRows(server, name, rows, ender);
    }

    /** [格子, 物品字符串, 数量] 行 → kit 的 41 格（ender = 末影箱 27 格，只取 enderchest.N 行）；解析不了的行跳过并记日志 */
    private static List<ItemStack> parseRows(MinecraftServer server, String name, List<String[]> rows, boolean ender) {
        ItemArgument parser = ItemArgument.item(Commands.createValidationContext(server.registryAccess()));
        int n = ender ? ENDER_SIZE : SIZE;
        List<ItemStack> items = new ArrayList<>(n);
        for (int i = 0; i < n; i++) items.add(ItemStack.EMPTY);
        for (String[] row : rows) {
            int slot = ender ? enderSlot(row[0]) : slotIndex(row[0]);
            if (slot < 0) continue;
            try {
                items.set(slot, parser.parse(new StringReader(row[1])).createItemStack(Integer.parseInt(row[2]), false));
            } catch (CommandSyntaxException | RuntimeException ex) {
                ModLog.LOG.warn("kit {} 的物品解析失败：{}", name, row[1]);
            }
        }
        return items;
    }

    /** 角色 kit 里格子名或物品字符串解析不了的行（"角色 格子：原因"） */
    public static List<String> characterParseErrors(MinecraftServer server) {
        ItemArgument parser = ItemArgument.item(Commands.createValidationContext(server.registryAccess()));
        List<String> bad = new ArrayList<>();
        for (var e : characters().entrySet()) {
            Set<String> used = new java.util.HashSet<>();
            for (String[] row : e.getValue()) {
                try {
                    // container.N 与 hotbar.N 是同一格：按解析后的下标查重
                    if (!used.add(enderSlot(row[0]) >= 0 ? "e" + enderSlot(row[0]) : "m" + slotIndex(row[0]))) bad.add(e.getKey() + " " + row[0] + ": 格子重复");
                    if (slotIndex(row[0]) < 0 && enderSlot(row[0]) < 0) bad.add(e.getKey() + " " + row[0] + ": 未知格子");
                    else {
                        ItemStack st = parser.parse(new StringReader(row[1])).createItemStack(Integer.parseInt(row[2]), false);
                        if (st.isEmpty()) bad.add(e.getKey() + " " + row[0] + ": 空物品");
                        else if (stackError(st) != null) bad.add(e.getKey() + " " + row[0] + ": " + stackError(st));
                    }
                } catch (CommandSyntaxException | RuntimeException ex) {
                    bad.add(e.getKey() + " " + row[0] + ": " + ex.getMessage());
                }
            }
        }
        if (characters().isEmpty()) bad.add("没有读到任何角色");
        return bad;
    }

    // ---------------- 势力 kit（docs/design/faction_kits.md，作者 10-30）：纯物品，阵营只作分组与标签 ----------------

    /** head = 图标用的玩家头（有名字的角色），否则 icon = 图标物品字符串 */
    public record FactionKit(String name, String category, String faction, String head, String icon, List<String[]> rows, String trimMaterial) {}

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

    private static Map<String, FactionKit> factionKits;
    /** 末影箱补给（faction_kits.json enderSupply）：kit id → [物品字符串, 数量] */
    private static Map<String, List<String[]>> enderSupply = Map.of();
    /** 追加层按兵种的数据（faction_kits.json fill，design/kit_unify_1210.md） */
    private static KitFillRules fillRules = KitFillRules.EMPTY;
    private static Map<String, Label> labels;
    private static Map<String, Integer> auxiliarySquads = Map.of();
    /** 个体卡的原剧打法与档位（faction_kits.json personCards，generation_1206 G4.5）：id → 卡；eras 键 = kit 键 */
    public record PersonCard(Map<String, Object> habits, Map<String, PersonCard> eras) {}
    private static Map<String, PersonCard> personCards = Map.of();
    /** kit 的时期取 faction_kits.json 的 period，note 只作职务说明。 */
    private static Map<String, String> periods = Map.of();
    /** 内置 kit 版本表（faction_kits.json builtinVersions） */
    private static Map<String, Integer> versions = Map.of();
    private static int defaultVersion = 1;
    /** Wraith 名字池（faction_kits.json roles."null:wraith"，first_principles_1104 G2） */
    private static List<String> wraithNames = List.of();

    private static synchronized void loadFactions() {
        if (factionKits != null) return;
        Map<String, FactionKit> kits = new LinkedHashMap<>();
        Map<String, Label> lab = new java.util.HashMap<>();
        try (InputStream in = Kits.class.getResourceAsStream("/fakesoldiers/faction_kits.json");
             Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            Map<String, String> per = new HashMap<>();
            Map<String, Integer> slots = new HashMap<>();
            for (var e : root.getAsJsonObject("kits").entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                List<String[]> rows = new ArrayList<>();
                JsonObject gear = o.has("rowsFrom") ? root.getAsJsonObject("kits").getAsJsonObject(o.get("rowsFrom").getAsString()) : o;
                // boss_kits.json 定格的 kit 在这里只有标签，内容只在 boss_kits（AG1128 R6.4）
                if (gear.has("rows")) for (JsonElement row : gear.getAsJsonArray("rows")) {
                    JsonArray a = row.getAsJsonArray();
                    rows.add(new String[]{a.get(0).getAsString(), a.get(1).getAsString(), a.get(2).getAsString()});
                }
                kits.put(e.getKey(), new FactionKit(o.get("name").getAsString(), o.get("category").getAsString(), o.get("faction").getAsString(),
                        o.has("head") ? o.get("head").getAsString() : null, o.has("icon") ? o.get("icon").getAsString() : null, rows,
                        o.has("trimMaterial") ? o.get("trimMaterial").getAsString() : null));
                lab.put(e.getKey(), new Label(Category.of(o.get("category").getAsString()), factionLabel(o.get("faction").getAsString()),
                        o.has("note") ? o.get("note").getAsString() : null));
                if (o.has("period")) per.put(e.getKey(), o.get("period").getAsString());
            }
            for (var e : root.getAsJsonObject("labels").entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                lab.put(e.getKey(), new Label(Category.of(o.get("category").getAsString()), factionLabel(o.get("faction").getAsString()),
                        o.has("note") ? o.get("note").getAsString() : null));
                if (o.has("auxiliarySquad")) slots.put(e.getKey(), o.get("auxiliarySquad").getAsInt());
                if (o.has("period")) per.put(e.getKey(), o.get("period").getAsString());
            }
            auxiliarySquads = Map.copyOf(slots);
            Map<String, PersonCard> cards = new HashMap<>();
            if (root.has("personCards")) for (var e : root.getAsJsonObject("personCards").entrySet())
                if (e.getValue().isJsonObject()) cards.put(e.getKey().toLowerCase(java.util.Locale.ROOT), personCard(e.getValue().getAsJsonObject(), "faction_kits.json personCards." + e.getKey()));
            if (root.has("personCards")) for (var e : root.getAsJsonObject("personCards").entrySet())
                if (e.getValue() instanceof JsonObject o && o.get("like") instanceof JsonPrimitive like && like.isString()) {
                    String id = e.getKey().toLowerCase(java.util.Locale.ROOT);
                    // like = 另一张卡的某个时期（kit 键，如 person:Wemmbu）：沿用那张卡的人物级 + 该时期的习惯，自己写的再盖上（MA1210）
                    String kit = like.getAsString(), who = kit.startsWith(KitIds.PERSON) ? personName(kit) : null;
                    PersonCard base = who == null ? null : cards.get(who.toLowerCase(java.util.Locale.ROOT)), own = cards.get(id);
                    PersonCard era = base == null ? null : base.eras().get(kit);
                    if (era == null) {
                        ModLog.dataFailure("faction_kits.json personCards." + e.getKey() + ".like", new IllegalArgumentException("no person card era " + like.getAsString()));
                        continue;
                    }
                    Map<String, Object> habits = new LinkedHashMap<>(base.habits());
                    habits.putAll(era.habits());
                    habits.putAll(own.habits());
                    cards.put(id, new PersonCard(java.util.Collections.unmodifiableMap(habits), own.eras()));
                }
            personCards = Map.copyOf(cards);
            if (root.has("roles") && root.getAsJsonObject("roles").has("null:wraith")) {
                JsonObject w = root.getAsJsonObject("roles").getAsJsonObject("null:wraith");
                List<String> names = new ArrayList<>();
                for (JsonElement n : w.getAsJsonArray("names")) names.add(n.getAsString());
                wraithNames = List.copyOf(names);
            }
            fillRules = KitFillRules.parse(root.has("fill") ? root.getAsJsonObject("fill") : null, kits.keySet());
            if (root.has("enderSupply")) {
                Map<String, List<String[]>> es = new HashMap<>();
                for (var e : root.getAsJsonObject("enderSupply").entrySet()) {
                    if (e.getKey().startsWith("_")) continue;
                    List<String[]> rows = new ArrayList<>();
                    for (JsonElement row : e.getValue().getAsJsonArray()) rows.add(new String[]{row.getAsJsonArray().get(0).getAsString(), row.getAsJsonArray().get(1).getAsString()});
                    es.put(e.getKey(), List.copyOf(rows));
                }
                enderSupply = Map.copyOf(es);
            }
            if (root.has("builtinVersions")) {
                JsonObject v = root.getAsJsonObject("builtinVersions");
                defaultVersion = v.get("default").getAsInt();
                Map<String, Integer> ids = new HashMap<>();
                for (var e : v.getAsJsonObject("ids").entrySet()) ids.put(e.getKey(), e.getValue().getAsInt());
                versions = Map.copyOf(ids);
            }
            periods = Map.copyOf(per);
        } catch (IOException | RuntimeException ex) {
            ModLog.LOG.error("读取 faction_kits.json 失败", ex);
        }
        labels = lab;
        factionKits = kits;
    }

    /** Wraith 名字池（G2）；数据缺失返回空表 */
    public static List<String> wraithNames() {
        loadFactions();
        return wraithNames;
    }

    public static KitFillRules fillRules() {
        loadFactions();
        return fillRules;
    }

    public static Map<String, FactionKit> factionKits() {
        loadFactions();
        return factionKits;
    }

    /** kit 列表里的类别与阵营：内置 kit 查 faction_kits.json（没登记的按"兵种 / 未标"），自建 kit 是"自建 / 玩家" */
    public static Label label(Kit k) {
        if (!k.isBuiltin()) return new Label(Category.CUSTOM, "玩家");
        loadFactions();
        return builtinLabel(k.builtin());
    }

    private static final Label IMPORTED_PERSON = new Label(Category.PERSON, "无");

    /** faction_kits.json 的 faction：有阵营文件的写阵营 id，显示名只取阵营文件的 label（G2 阵营名一处）；没有阵营文件的分组（BAT、MCTiers、无）原样 */
    static String factionLabel(String tag) {
        return FactionDefs.name(tag);
    }

    public static Map<String, Integer> auxiliarySquads() {
        loadFactions();
        return auxiliarySquads;
    }

    /** 读坏的档位 / 习惯项按 C20 记一次并跳过 */
    static PersonCard personCard(JsonObject o, String path) {
        Map<String, Object> habits = new LinkedHashMap<>();
        if (o.get("habits") instanceof JsonObject h) for (var e : h.entrySet()) {
            if (e.getValue() instanceof JsonPrimitive v && (v.isNumber() || v.isString())) habits.put(e.getKey(), v.isString() ? v.getAsString() : (Object) v.getAsDouble());
            else ModLog.dataFailure(path + ".habits." + e.getKey(), new IllegalArgumentException("habit must be a number or a string"));
        }
        Map<String, PersonCard> eras = new LinkedHashMap<>();
        if (o.get("eras") instanceof JsonObject era) for (var e : era.entrySet())
            eras.put(e.getKey(), personCard(e.getValue().getAsJsonObject(), path + ".eras." + e.getKey()));
        return new PersonCard(java.util.Collections.unmodifiableMap(habits), java.util.Collections.unmodifiableMap(eras));
    }

    /** 个体卡表（只读，单测查键用） */
    public static Map<String, PersonCard> personCards() {
        loadFactions();
        return personCards;
    }

    /** 穿这套 kit 的个体卡 (id, 时期) 的原剧打法：id 级缺省，时期逐项盖过；没有为空 */
    public static Map<String, Object> cardHabits(String kit) {
        String key = kit;
        return cardHabits(personCards(), key == null ? null : person(key), key);
    }
    static Map<String, Object> cardHabits(Map<String, PersonCard> cards, String name, String key) {
        Map<String, Object> out = new LinkedHashMap<>();
        PersonCard own = idCard(cards, name), era = eraCard(cards, key);
        if (own != null) out.putAll(own.habits());
        if (era != null) out.putAll(era.habits());
        return out;
    }

    private static PersonCard idCard(Map<String, PersonCard> cards, String name) {
        return name == null ? null : cards.get(name.toLowerCase(java.util.Locale.ROOT));
    }

    /** 时期位按 kit 键查（领袖变体的 kit 可能没有 head，不经 person） */
    private static PersonCard eraCard(Map<String, PersonCard> cards, String key) {
        if (key == null) return null;
        for (PersonCard card : cards.values()) if (card.eras().containsKey(key)) return card.eras().get(key);
        return null;
    }

    public static Label builtinLabel(String id) {
        if (DEV_LEADER.equals(id)) return new Label(Category.LEADER, "无");
        loadFactions();
        Label l = labels.get(id);
        if (l != null) return l;
        KitEras.Era era = KitEras.era(id);
        if (era == null) return new Label(Category.TROOP, "未标");
        Label family = labels.get(era.family());
        return family == null ? IMPORTED_PERSON : new Label(family.category(), family.faction());
    }

    /** kit 的时期（faction_kits.json 的 period，原样，如「JamatoP 时期」）；没写为 null。note 只是职务说明，不再当时期用（作者 11-20） */
    public static String period(Kit k) {
        if (!k.isBuiltin()) return null;
        loadFactions();
        return builtinPeriod(k.builtin());
    }

    static String builtinPeriod(String kit) {
        loadFactions();
        KitEras.Era era = KitEras.era(kit);
        return periods.containsKey(kit) || era == null ? periods.get(kit) : era.period();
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
        String who = person(id), name = builtinName(id);
        for (String o : ids)
            if (!o.equals(id) && (builtinName(o).equals(name) || who != null && who.equals(person(o)))) return true;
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

    /** 命令里的 kit 写法（KitStore.parseRef）→ Kits.list 下标 */
    public static Resolved resolve(List<Kit> kits, String text) {
        KitStore.Ref r = KitStore.parseRef(text);
        if (r == null) return new Resolved(-1, "看不懂「" + text + "」：写 <类别> <编号>（如 兵种 4、自建 3）或内置 id（如 law:lawman）");
        if (r.id() != null) {
            for (int i = 0; i < kits.size(); i++) if (kits.get(i).isBuiltin() && kits.get(i).builtin().equalsIgnoreCase(r.id()))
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

    private static Host host;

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

    /** 内置 kit 现行版本：faction_kits.json builtinVersions（ids 里单列的取它，其余取 default） */
    public static int builtinVersion(String id) {
        KitEras.Era era = KitEras.era(id);
        if (era != null) return era.ver();
        loadFactions();
        Integer v = versions.get(id);
        return v != null ? v : defaultVersion;
    }

    static String preferredEra(UUID player, String family) {
        return KitStore.preferredEra(WorldState.root(), player, family);
    }

    public static boolean rememberEra(UUID player, String family, String era) {
        JsonObject root = WorldState.root();
        if (era.equals(KitStore.preferredEra(root, player, family))) return true;
        return persist(() -> KitStore.putPreferredEra(root, player, family, era), KitStore.ERA_PREFERENCES);
    }

    private static ItemStack parseItem(MinecraftServer server, String item, int count) {
        try {
            return ItemArgument.item(Commands.createValidationContext(server.registryAccess()))
                    .parse(new StringReader(item)).createItemStack(count, false);
        } catch (CommandSyntaxException | RuntimeException ex) {
            ModLog.LOG.warn("物品解析失败：{}", item);
            return new ItemStack(Items.CHEST);
        }
    }

    /** 势力 kit 里格子名、物品字符串或图标解析不了的（"id 格子：原因"） */
    public static List<String> factionParseErrors(MinecraftServer server) {
        ItemArgument parser = ItemArgument.item(Commands.createValidationContext(server.registryAccess()));
        List<String> bad = new ArrayList<>();
        for (var e : factionKits().entrySet()) {
            Set<Integer> used = new java.util.HashSet<>();
            for (String[] row : e.getValue().rows()) {
                try {
                    // 末影箱行（enderchest.N）另编号，不和背包格查重
                    int slot = enderSlot(row[0]) >= 0 ? SIZE + enderSlot(row[0]) : slotIndex(row[0]);
                    if (slot < 0 || slot >= SIZE + ENDER_SIZE) bad.add(e.getKey() + " " + row[0] + ": 未知格子");
                    else if (!used.add(slot)) bad.add(e.getKey() + " " + row[0] + ": 格子重复");
                    ItemStack st = parser.parse(new StringReader(row[1])).createItemStack(Integer.parseInt(row[2]), false);
                    if (st.isEmpty()) bad.add(e.getKey() + " " + row[0] + ": 空物品");
                    else if (stackError(st) != null) bad.add(e.getKey() + " " + row[0] + ": " + stackError(st));
                } catch (CommandSyntaxException | RuntimeException ex) {
                    bad.add(e.getKey() + " " + row[0] + ": " + ex.getMessage());
                }
            }
            if (e.getValue().head() == null) {
                String icon = e.getValue().icon();
                try {
                    if (icon == null || parser.parse(new StringReader(icon)).createItemStack(1, false).isEmpty()) bad.add(e.getKey() + ": 没有图标");
                } catch (CommandSyntaxException | RuntimeException ex) {
                    bad.add(e.getKey() + " 图标：" + ex.getMessage());
                }
            }
        }
        for (var e : enderSupply.entrySet()) {
            if (builtinDefault(server, e.getKey()) == null) bad.add("enderSupply " + e.getKey() + ": 没有这套内置 kit");
            int stacks = 0;
            for (String[] row : e.getValue()) {
                try {
                    ItemStack st = parser.parse(new StringReader(row[0])).createItemStack(1, false);
                    if (st.isEmpty()) bad.add("enderSupply " + e.getKey() + " " + row[0] + ": 空物品");
                    else stacks += (Integer.parseInt(row[1]) + st.getMaxStackSize() - 1) / st.getMaxStackSize();
                } catch (CommandSyntaxException | RuntimeException ex) {
                    bad.add("enderSupply " + e.getKey() + " " + row[0] + ": " + ex.getMessage());
                }
            }
            if (stacks > ENDER_SIZE) bad.add("enderSupply " + e.getKey() + ": " + stacks + " 组超过末影箱 27 格");
        }
        if (factionKits().isEmpty()) bad.add("没有读到任何势力 kit");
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
    private static boolean persist(Runnable mutation, String... keys) {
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

    private static boolean persist(UUID owner, java.util.function.Consumer<JsonObject> mutation) {
        return WorldState.players().edit(owner, doc -> {
            mutation.accept(doc);
            return true;
        });
    }

    /** 自建 kit 的归档标签：只用于目录筛选，随原行读写，不参与解析与分享 */
    public record Archive(Category category, List<String> factions) {
        public Archive {
            if (category == Category.CUSTOM) throw new IllegalArgumentException("archive category");
            factions = List.copyOf(factions);
        }
    }

    /**
     * 新建草稿：首次保存才分配编号；plan = 随机方案引用或 null；cells = 单格设置（KitRandom.CELLS 的一项，随背包区保存，不改原对象）。
     * 物品按 ItemStack.matches 比较（编辑页的脏检查与过期复验）
     */
    public record Draft(String name, List<ItemStack> items, List<ItemStack> ender, String icon, Archive archive, String plan, JsonObject cells) {
        public Draft(String name, List<ItemStack> items, List<ItemStack> ender, String icon, Archive archive, String plan) {
            this(name, items, ender, icon, archive, plan, new JsonObject());
        }

        public Draft withItems(List<ItemStack> next) { return new Draft(name, next, ender, icon, archive, plan, cells); }
        public Draft withEnder(List<ItemStack> next) { return new Draft(name, items, next, icon, archive, plan, cells); }
        public Draft withName(String next) { return new Draft(next, items, ender, icon, archive, plan, cells); }
        public Draft withIcon(String next) { return new Draft(name, items, ender, next, archive, plan, cells); }
        public Draft withArchive(Archive next) { return new Draft(name, items, ender, icon, next, plan, cells); }

        /** 一格的单独设置；空对象 = 去掉 */
        public Draft withCell(int slot, JsonObject cell) {
            JsonObject next = cells.deepCopy();
            if (cell == null || cell.isEmpty()) next.remove(Integer.toString(slot));
            else next.add(Integer.toString(slot), cell.deepCopy());
            return new Draft(name, items, ender, icon, archive, plan, next);
        }

        public JsonObject cell(int slot) {
            return cells.get(Integer.toString(slot)) instanceof JsonObject cell ? cell.deepCopy() : new JsonObject();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Draft d && java.util.Objects.equals(name, d.name) && sameItems(items, d.items) && sameItems(ender, d.ender)
                    && java.util.Objects.equals(icon, d.icon) && java.util.Objects.equals(archive, d.archive) && java.util.Objects.equals(plan, d.plan)
                    && cells.equals(d.cells);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(name, icon, archive, plan);
        }
    }

    /** 编辑页草稿的起点：内置 / Dev 用生效内容，自建带名字、图标与归档 */
    public static Draft draft(MinecraftServer server, UUID owner, Kit kit) {
        JsonObject root = WorldState.players().read(owner);
        Kit now = spawnKit(server, spawnRef(kit), owner);
        if (now == null) return null;
        return new Draft(now.name(), now.items(), now.ender(), now.iconId(), now.isBuiltin() ? null : archive(root, now.no()), null,
                KitRandom.cells(root, spawnRef(kit)));
    }

    /**
     * 编辑页 53（pecho_ui_1214 §4.1）：按身份（内置 id / custom:N）只写这一区，两区独立；自建同一次写入名字、图标与归档，
     * 内置与 Dev 写个人覆盖。信物与绑定批次的钓竿不存
     */
    public static boolean save(MinecraftServer server, UUID owner, String ref, boolean ender, Draft draft) {
        List<ItemStack> section = ender ? draft.ender() : draft.items();
        int size = ender ? ENDER_SIZE : SIZE;
        List<ItemStack> clean = section == null ? null : new ArrayList<>(size);
        if (clean != null) for (int i = 0; i < size; i++) clean.add(keep(i < section.size() ? section.get(i) : ItemStack.EMPTY));
        return WorldState.players().edit(owner, root -> {
            if (!ender) KitRandom.putCells(root, ref, draft.cells(), clean);
            if (!ref.startsWith(CUSTOM_REF)) {
                if (ender) KitStore.putEnder(root, ref, clean == null ? null : encode(server, clean));
                else KitStore.putOverride(root, ref, encode(server, clean));
                return true;
            }
            Kit now = custom(server, root, ref);
            if (now == null) return false;
            List<ItemStack> items = ender ? now.items() : clean;
            writeCustom(server, root, new Kit(draft.name(), items, ender ? clean : now.ender(), null, kitClass(items), false, now.no(), draft.icon()));
            JsonArray rows = root.getAsJsonArray("kits");
            JsonObject row = rows.get(KitStore.rowIndex(rows, now.no())).getAsJsonObject();
            if (draft.icon() == null) row.remove(ICON);
            else row.addProperty(ICON, draft.icon());
            putArchive(row, draft.archive());
            return true;
        });
    }

    /** 编辑页 51：内置与 Dev 撤销这一区的个人覆盖；自建只有末影箱区可取消箱定义（删条目走 EntryStore.delete） */
    public static boolean reset(MinecraftServer server, UUID owner, String ref, boolean ender) {
        return WorldState.players().edit(owner, root -> {
            if (!ref.startsWith(CUSTOM_REF)) {
                if (ender) KitStore.putEnder(root, ref, null);
                else {
                    KitStore.removeOverride(root, ref);
                    KitRandom.putCells(root, ref, new JsonObject(), List.of());
                }
                return true;
            }
            Kit now = ender ? custom(server, root, ref) : null;
            if (now == null) return false;
            writeCustom(server, root, new Kit(now.name(), now.items(), null, null, now.kitClass(), false, now.no(), now.iconId()));
            return true;
        });
    }

    /** 一次写入名字、两区物品、图标、归档和方案绑定，返回编号；失败为 0，编号不消耗 */
    public static int create(MinecraftServer server, UUID owner, Draft draft) {
        if (draft.name() == null || draft.name().isBlank()) return 0;
        List<ItemStack> items = new ArrayList<>(SIZE), ender = draft.ender() == null ? null : new ArrayList<>(ENDER_SIZE);
        for (int i = 0; i < SIZE; i++) items.add(keep(i < draft.items().size() ? draft.items().get(i) : ItemStack.EMPTY));
        if (ender != null) for (int i = 0; i < ENDER_SIZE; i++) ender.add(keep(i < draft.ender().size() ? draft.ender().get(i) : ItemStack.EMPTY));
        int[] no = {0};
        boolean saved = WorldState.players().edit(owner, root -> {
            do {
                no[0] = KitStore.takeNo(root);
            } while (no[0] > 0 && host.kitInUse(owner, root, no[0]));
            if (no[0] == 0) return false;
            writeCustom(server, root, new Kit(draft.name(), items, ender, null, kitClass(items), false, no[0], draft.icon()));
            JsonObject row = root.getAsJsonArray("kits").get(KitStore.rowIndex(root.getAsJsonArray("kits"), no[0])).getAsJsonObject();
            if (draft.icon() != null) row.addProperty(ICON, draft.icon());
            putArchive(row, draft.archive());
            KitRandom.putCells(root, CUSTOM_REF + no[0], draft.cells(), items);
            if (draft.plan() != null) {
                JsonObject bindings = root.get(KitRandom.KEY) instanceof JsonObject b ? b : new JsonObject();
                bindings.addProperty(CUSTOM_REF + no[0], draft.plan());
                root.add(KitRandom.KEY, bindings);
            }
            return true;
        });
        return saved ? no[0] : 0;
    }

    public static Archive archive(JsonObject root, int no) {
        JsonArray rows = root.get("kits") instanceof JsonArray r ? r : new JsonArray();
        int index = KitStore.rowIndex(rows, no);
        if (index < 0 || !(rows.get(index) instanceof JsonObject row)) return null;
        // putArchive 允许只归阵营不归类别
        Category category = row.get("category") instanceof JsonPrimitive c ? Category.of(c.getAsString()) : null;
        List<String> factions = row.get("faction") instanceof JsonArray f ? f.asList().stream().map(JsonElement::getAsString).toList() : List.of();
        return category == null && factions.isEmpty() ? null : new Archive(category, factions);
    }

    public static boolean setArchive(UUID owner, int no, Archive archive) {
        return WorldState.players().edit(owner, root -> {
            if (!(root.get("kits") instanceof JsonArray rows) || KitStore.rowIndex(rows, no) < 0) return false;
            putArchive(rows.get(KitStore.rowIndex(rows, no)).getAsJsonObject(), archive);
            return true;
        });
    }

    private static void putArchive(JsonObject row, Archive archive) {
        row.remove("category");
        row.remove("faction");
        if (archive == null) return;
        if (archive.category() != null) row.addProperty("category", archive.category().name().toLowerCase(java.util.Locale.ROOT));
        JsonArray factions = new JsonArray();
        archive.factions().forEach(factions::add);
        row.add("faction", factions);
    }

    /** 整套写入；只有落盘成功才发布修改。 */
    public static boolean set(MinecraftServer server, UUID owner, int index, List<ItemStack> items) {
        List<Kit> kits = list(server, owner);
        if (index < 0 || index >= kits.size()) return false;
        List<ItemStack> clean = new ArrayList<>(SIZE);
        for (int i = 0; i < SIZE; i++) clean.add(keep(i < items.size() ? items.get(i) : ItemStack.EMPTY));
        Kit k = kits.get(index);
        return persist(owner, root -> {
            if (k.isBuiltin()) {
                KitStore.putOverride(root, k.builtin(), encode(server, clean));
            } else {
                writeCustom(server, root, new Kit(k.name(), clean, k.ender(), null, kitClass(clean), false, k.no(), k.iconId()));
            }
        });
    }

    /** null = 撤销末影箱覆盖；有默认末影箱时恢复默认。 */
    public static boolean setEnder(MinecraftServer server, UUID owner, int index, List<ItemStack> ender) {
        List<Kit> kits = list(server, owner);
        if (index < 0 || index >= kits.size()) return false;
        List<ItemStack> clean = ender == null ? null : new ArrayList<>(ENDER_SIZE);
        if (clean != null) for (int i = 0; i < ENDER_SIZE; i++) clean.add(keep(i < ender.size() ? ender.get(i) : ItemStack.EMPTY));
        Kit k = kits.get(index);
        return persist(owner, root -> {
            if (k.isBuiltin()) {
                KitStore.putEnder(root, k.builtin(), encode(server, clean));
            } else {
                writeCustom(server, root, new Kit(k.name(), k.items(), clean, null, k.kitClass(), false, k.no(), k.iconId()));
            }
        });
    }

    public static boolean restoreDefault(MinecraftServer server, UUID owner, int index) {
        List<Kit> kits = list(server, owner);
        if (index < 0 || index >= kits.size() || !kits.get(index).isBuiltin()) return false;
        return persist(owner, root -> KitStore.removeOverride(root, kits.get(index).builtin()));
    }

    public static boolean delete(MinecraftServer server, UUID owner, int index) {
        List<Kit> kits = list(server, owner);
        if (index < 0 || index >= kits.size() || kits.get(index).isBuiltin()) return false;
        var kit = kits.get(index);
        return WorldState.players().edit(owner, root -> {
            JsonArray rows = root.getAsJsonArray("kits");
            int row = KitStore.rowIndex(rows, kit.no());
            if (row < 0 || host.kitInUse(owner, root, kit.no())) return false;
            rows.remove(row);
            if (root.get(KitRandom.KEY) instanceof JsonObject random) random.remove(spawnRef(kit));
            KitRandom.putCells(root, spawnRef(kit), new JsonObject(), List.of());
            return true;
        });
    }

    public static boolean deleteCorrupt(UUID owner, CorruptCustom selected) {
        return WorldState.players().edit(owner, root -> {
            if (!(root.get("kits") instanceof JsonArray rows) || selected.index >= rows.size()
                    || !selected.snapshot.equals(rows.get(selected.index))) return false;
            int no = selected.snapshot instanceof JsonObject row ? KitStore.customNumber(row.get(KitStore.NO)) : 0;
            if (no > 0 && host.kitInUse(owner, root, no)) return false;
            rows.remove(selected.index);
            if (no > 0 && KitStore.rowIndex(rows, no) < 0 && root.get(KitRandom.KEY) instanceof JsonObject random)
                random.remove("custom:" + no);
            if (no > 0 && KitStore.rowIndex(rows, no) < 0) KitRandom.putCells(root, "custom:" + no, new JsonObject(), List.of());
            return true;
        });
    }

    private static final String ICON = "icon";

    /** 自建 kit 设过的图标（只记物品种类），没设或认不出为 null */
    private static ItemStack customIcon(String id) {
        Identifier key = id == null ? null : Identifier.tryParse(id);
        return key != null && BuiltInRegistries.ITEM.containsKey(key) ? new ItemStack(BuiltInRegistries.ITEM.getValue(key)) : null;
    }

    public static boolean rename(MinecraftServer server, UUID owner, int index, String name) {
        List<Kit> kits = list(server, owner);
        if (index < 0 || index >= kits.size() || kits.get(index).isBuiltin()) return false;
        Kit k = kits.get(index);
        return persist(owner, root -> writeCustom(server, root, new Kit(name, k.items(), k.ender(), null, k.kitClass(), false, k.no(), k.iconId())));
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

    /**
     * 保存 NULL 军衔 kit / _slicee 重锤手 kit 时提示假人会缺什么；不是这几套返回空表。武器按整个背包（36 格）查：出生整理与运行中的背包整理会自己把武器拿上快捷栏
     * （v3_contracts §9）；散装补给连副手、盔甲格一起查。
     */
    public static List<String> botWarnings(String id, List<ItemStack> items) {
        List<String> out = new ArrayList<>();
        if (jamatoTroop(id)) id = "null:" + nullRank(id);
        if (id == null || !NULL_IDS.contains(id)) return out;
        boolean melee = false, crossbow = false, mace = false, rockets = false, apple = false, food = false, block = false;
        for (int i = 0; i < Math.min(SIZE, items.size()); i++) {
            ItemStack item = items.get(i);
            if (i < 36) {
                melee |= ItemCaps.sword(item) || ItemCaps.axe(item) || ItemCaps.spear(item) || ItemCaps.vanillaMace(item);
                crossbow |= item.is(Items.CROSSBOW);
                mace |= ItemCaps.vanillaMace(item);
            }
            // Pack supplies are fetched when used (Fetch, hotbar_v2 §2); absence from the hotbar does not mean absence of the ability.
            rockets |= item.is(Items.FIREWORK_ROCKET);
            apple |= ItemCaps.apple(item) || ItemCaps.enchantedApple(item);
            food |= ItemCaps.food(item);
            block |= ItemCaps.block(item);
        }
        switch (id) {
            case "null:soldier" -> { if (!melee) out.add("缺少近战武器"); }
            case "null:general" -> {
                if (!crossbow) out.add("缺少弩");
                else if (!rockets) out.add("缺少烟花");
                if (!melee) out.add("缺少近战武器");
            }
            default -> { if (!mace) out.add("缺少重锤"); }
        }
        if (!apple) out.add("缺少金苹果");
        if (!food) out.add("缺少食物");
        if (!block) out.add("缺少方块");
        return out;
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
        for (int i = 0; i < 36; i++) items.set(i, keep(inv.getItem(i)));
        for (int i = 0; i < 4; i++) items.set(36 + i, keep(p.getItemBySlot(ARMOR[i])));
        items.set(40, keep(p.getItemBySlot(EquipmentSlot.OFFHAND)));
        return items;
    }

    /** 玩家末影箱的 27 格 */
    public static List<ItemStack> snapshotEnder(ServerPlayer p) {
        var chest = p.getEnderChestInventory();
        List<ItemStack> items = new ArrayList<>(ENDER_SIZE);
        for (int i = 0; i < ENDER_SIZE; i++) items.add(i < chest.getContainerSize() ? keep(chest.getItem(i)) : ItemStack.EMPTY);
        return items;
    }

    /**
     * 按快捷栏推断 kitClass：有锤 → mace，有末地水晶 → crystal，有重生锚 → anchor，有矛 → spear，有剑 → sword，有斧 → axe；
     * 都没有按 sword。锤套、水晶套通常也带剑，所以按这个优先级而不是格子顺序。
     */
    public static String kitClass(List<ItemStack> items) {
        boolean spear = false, sword = false, axe = false, crystal = false, anchor = false;
        for (int i = 0; i < 9 && i < items.size(); i++) {
            ItemStack s = items.get(i);
            if (ItemCaps.vanillaMace(s)) return "mace";
            crystal |= s.is(Items.END_CRYSTAL);
            anchor |= s.is(Items.RESPAWN_ANCHOR);
            spear |= ItemCaps.spear(s);
            sword |= ItemCaps.sword(s);
            axe |= ItemCaps.axe(s);
        }
        return crystal ? "crystal" : anchor ? "anchor" : spear ? "spear" : sword ? "sword" : axe ? "axe" : "sword";
    }

    /** 存进 kit 的物品：信物与已绑定批次的钓竿不存 */
    private static ItemStack keep(ItemStack s) {
        return sanitized(s, true);
    }

    /** 发给玩家的 kit 物品：不发绑定批次的钓竿 */
    private static ItemStack issued(ItemStack s) {
        return sanitized(s, false);
    }

    private static ItemStack sanitized(ItemStack stack, boolean saving) {
        if (saving && ItemCaps.token.test(stack) || !DeploymentRod.binding(stack).isEmpty()) return ItemStack.EMPTY;
        // 发给玩家的 kit 不再按 NULL 军此刻的时期滤掉号角 / 珍珠竿 / 轨道炮竿：召出 JamatoP 后 NULL 军是 JamatoP 时期，玩家的 kit 里这些工具被扣下（作者 11-17）；用的时候照旧按工具那支军队的时期判
        ItemStack copy = SupplyMarks.clean(stack);
        if (SupplyMarks.box(stack)) {
            var items = SupplyMarks.boxContentsCopy(stack);
            boolean changed = false;
            for (int i = 0; i < items.size(); i++) {
                ItemStack item = items.get(i);
                if (!saving) {
                    ItemStack allowed = sanitized(item, false);
                    if (!ItemStack.matches(item, allowed)) { items.set(i, allowed); changed = true; }
                }
                if (SupplyMarks.marked(item)) {items.set(i,SupplyMarks.clean(item));changed=true;}
                if (saving && ItemCaps.token.test(item) || !DeploymentRod.binding(item).isEmpty()) {
                    items.set(i, ItemStack.EMPTY); changed = true;
                }
            }
            if (changed) copy.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(items));
        }
        return copy;
    }

    // ---------------- 发放 ----------------

    public static void apply(ServerPlayer p, List<ItemStack> items, List<ItemStack> ender) {
        apply(p, items, ender, ItemStack.EMPTY, null);
    }

    /**
     * 领袖信物（design/faction_kits.md §7.9，作者 10-31「领袖特殊物品依旧默认放副手换kit不替换」）：任何一支军队的有效信物；
     * 领 kit 时身上带着的每一件都留下（design/army_model.md S2.10：原来只认 NULL 的、只留一枚，领一套 kit 会把另外两支军队的信物清掉）
     */
    public static boolean isLeaderToken(ItemStack s) {
        return host.tokenArmy(s) != null;
    }

    public static boolean isTokenOnlyKit(String id) {
        return id != null && isTokenOnlyKit(FactionDefs.leaderKitOwner(id));
    }

    private static boolean isTokenOnlyKit(FactionDefs.Era era) {
        return era != null && FactionDefs.token(era.faction()).tokenOnlyKit();
    }

    /**
     * 清空背包后按 kit 填满（作者 11-13「只保留领袖物品如图腾」）。身上的每件领袖信物（isLeaderToken）都留下：副手里的那件不动——挪走副手的
     * NULL 图腾，下一次致命伤就从「图腾保命」变成直接死亡；副手不是信物时，背包里靠前的那一件进副手（作者 10-31「领袖特殊物品依旧默认放副手」，
     * 只带一件时与改前相同），其余的留在原来的格子。freshTotem（领首领 kit 时现发的那枚）副手不是信物就进副手，否则进第一个空格。
     * 被信物占住的格子里的 kit 物品改放空格，没有空格才丢在脚下——丢的只会是 kit 物品，永不丢出信物。这是「领到的要和编辑界面逐格一致」
     *（作者 11-13）的一处例外：信物占着的格除外。
     * ender 不为 null 时整箱替换末影箱（空箱也替换 = 清空）；为 null 不动末影箱。
     */
    public static void apply(ServerPlayer p, List<ItemStack> items, List<ItemStack> ender, ItemStack freshTotem, String claimedArmy) {
        host.retireSupplies(p);
        var inv = p.getInventory();
        // generation_1206 G3.2：只留领袖信物，工具（含绑定了投送的钓竿）一律清掉
        ItemStack[] tokens = new ItemStack[inv.getContainerSize()];
        for (int i = 0; i < inv.getContainerSize(); i++) if (isLeaderToken(inv.getItem(i))) tokens[i] = inv.getItem(i).copy();
        ItemStack toOffhand = ItemStack.EMPTY;
        // 兵拿着的信物留在原格、不进副手（army_model_addendum_1115：NULL 图腾在兵手上不能弹）
        if (freshTotem.isEmpty() && !host.isRegisteredUnit(p) && !isLeaderToken(p.getOffhandItem())) for (int i = 0; i < tokens.length && toOffhand.isEmpty(); i++) if (tokens[i] != null) {
            toOffhand = tokens[i];
            tokens[i] = null;
        }
        // 首领 kit 副手上与这支军队信物同种的那件由信物顶替、不再发（作者 11-17：LettuceK 的盾 + LAW 信物盾 = 两面）。信物是新发的还是身上原有的都算；
        // 信物照下面的规则去副手或背包。不同种的（NULL 的图腾对 kit 的副手）照旧
        ItemStack own = freshTotem;
        if (claimedArmy != null) {
            for (int i = 0; i < tokens.length && own.isEmpty(); i++) if (tokens[i] != null && claimedArmy.equals(host.tokenArmy(tokens[i]))) own = tokens[i];
            if (own.isEmpty() && claimedArmy.equals(host.tokenArmy(toOffhand))) own = toOffhand;
        }
        ItemStack kitOffhand = issued(items.get(40));
        inv.clearContent();
        for (int i = 0; i < 36; i++) inv.setItem(i, issued(items.get(i)));
        for (int i = 0; i < 4; i++) p.setItemSlot(ARMOR[i], issued(items.get(36 + i)));
        p.setItemSlot(EquipmentSlot.OFFHAND, !own.isEmpty() && kitOffhand.is(own.getItem()) ? ItemStack.EMPTY : kitOffhand);
        List<ItemStack> displaced = new ArrayList<>();
        for (int i = 0; i < tokens.length; i++) if (tokens[i] != null) {
            if (!inv.getItem(i).isEmpty()) displaced.add(inv.getItem(i).copy());
            inv.setItem(i, tokens[i]);
        }
        if (!toOffhand.isEmpty()) {
            if (!p.getOffhandItem().isEmpty()) displaced.add(p.getOffhandItem().copy());
            p.setItemSlot(EquipmentSlot.OFFHAND, toOffhand);
        }
        if (!freshTotem.isEmpty()) {
            if (!isLeaderToken(p.getOffhandItem())) {
                if (!p.getOffhandItem().isEmpty()) displaced.add(p.getOffhandItem().copy());
                p.setItemSlot(EquipmentSlot.OFFHAND, freshTotem);
            } else {
                // 副手已经是另一支军队的信物：新发的进主背包第一个空格；没有空格就腾出最后一个不是信物的格
                int at = -1;
                for (int i = 0; i < 36 && at < 0; i++) if (inv.getItem(i).isEmpty()) at = i;
                for (int i = 35; i >= 0 && at < 0; i--) if (!isLeaderToken(inv.getItem(i))) {
                    displaced.add(inv.getItem(i).copy());
                    at = i;
                }
                inv.setItem(at, freshTotem);
            }
        }
        // 只放进主背包的空格（不并进同类的堆：那会改掉别的格子里 kit 给的数量）；没有空格才丢在脚下
        for (ItemStack moved : displaced) {
            int at = -1;
            for (int i = 0; i < 36 && at < 0; i++) if (inv.getItem(i).isEmpty()) at = i;
            if (at >= 0) inv.setItem(at, moved);
            else p.drop(moved, false);
        }
        var chest = p.getEnderChestInventory();
        List<ItemStack> current = new ArrayList<>(chest.getContainerSize());
        for (int i = 0; i < chest.getContainerSize(); i++) current.add(chest.getItem(i));
        List<ItemStack> next = KitStore.enderAfterClaim(current, ender, ItemStack.EMPTY);
        if (next != current) for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, issued(next.get(i)));
        p.inventoryMenu.broadcastChanges();
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        synchronized (Kits.class) {
            packs = Map.of();
            IMPORTED.clear();
            importedFor = null;
        }
    }
}
