package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Kits 里不碰 Minecraft 类型的规则（便于单测）：内置 kit 的覆盖怎么存，领 kit 时保留的东西放不放回去，末影箱领不领，默认 kit 的末影箱放哪格。
 * 覆盖存在 playerecho.json 的 kitOverrides：{内置 id: {items: [41 格编码后的物品或 null], ender: [27 格]}}，两段各自可缺：
 * 缺 items 用默认背包，缺 ender = 这套 kit 没设末影箱（领取时不动末影箱）。自建 kit 的 ender 同样是 kits 条目里的可选字段。
 */
public final class KitStore {
    public static final String KEY = "kitOverrides";
    public static final String ERA_PREFERENCES = "kitEraPreferences";
    public static final String ITEMS = "items", ENDER = "ender";

    private KitStore() {}

    public static String preferredEra(JsonObject root, UUID player, String family) {
        if (!(root.get(ERA_PREFERENCES) instanceof JsonObject all)
                || !(all.get(player.toString()) instanceof JsonObject choices)) return null;
        return choices.get(family) instanceof JsonPrimitive era && era.isString() ? era.getAsString() : null;
    }

    public static void putPreferredEra(JsonObject root, UUID player, String family, String era) {
        JsonObject all = root.get(ERA_PREFERENCES) instanceof JsonObject saved ? saved : new JsonObject();
        String playerKey = player.toString();
        JsonObject choices = all.get(playerKey) instanceof JsonObject saved ? saved : new JsonObject();
        choices.addProperty(family, era);
        all.add(playerKey, choices);
        root.add(ERA_PREFERENCES, all);
    }

    /** 内置 kit id 的背包覆盖，补齐 / 截断到 size 格；没有覆盖返回 null */
    public static List<JsonElement> override(JsonObject root, String id, int size) {
        JsonObject o = entry(root, id);
        return o == null ? null : section(o, ITEMS, size);
    }

    /** 内置 kit id 的末影箱覆盖；没设返回 null */
    public static List<JsonElement> ender(JsonObject root, String id, int size) {
        JsonObject o = entry(root, id);
        return o == null ? null : section(o, ENDER, size);
    }

    /** 这套内置 kit 有没有任何覆盖（面板标「已修改」） */
    public static boolean edited(JsonObject root, String id) {
        return entry(root, id) != null;
    }

    /** kit 条目里的一段（items / ender），补齐 / 截断到 size 格；没有或格式不对返回 null */
    public static List<JsonElement> section(JsonObject o, String field, int size) {
        if (!o.has(field) || !o.get(field).isJsonArray()) return null;
        JsonArray arr = o.getAsJsonArray(field);
        List<JsonElement> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) out.add(i < arr.size() ? arr.get(i) : JsonNull.INSTANCE);
        return out;
    }

    /** 写一段；items 为 null 时删掉这段 */
    public static void putSection(JsonObject o, String field, List<JsonElement> items) {
        if (items == null) {
            o.remove(field);
            return;
        }
        JsonArray arr = new JsonArray();
        for (JsonElement e : items) arr.add(e == null ? JsonNull.INSTANCE : e);
        o.add(field, arr);
    }

    /** 存背包覆盖，末影箱那段不动 */
    public static void putOverride(JsonObject root, String id, List<JsonElement> items) {
        put(root, id, ITEMS, items);
    }

    /** 存末影箱覆盖；ender 为 null = 取消末影箱（领取时不动末影箱），背包那段不动 */
    public static void putEnder(JsonObject root, String id, List<JsonElement> ender) {
        put(root, id, ENDER, ender);
    }

    /** 背包恢复默认：删掉背包覆盖（末影箱那段不动），返回原来有没有 */
    public static boolean removeOverride(JsonObject root, String id) {
        JsonObject o = entry(root, id);
        if (o == null || !o.has(ITEMS)) return false;
        put(root, id, ITEMS, null);
        return true;
    }

    /** 按现行 id 找 */
    private static JsonObject entry(JsonObject root, String id) {
        if (!root.has(KEY) || !root.get(KEY).isJsonObject()) return null;
        JsonObject all = root.getAsJsonObject(KEY);
        return all.get(id) instanceof JsonObject o ? o : null;
    }

    /** 保留未知元数据；条目完全为空才移除，最后一个条目删掉后不留空对象。 */
    private static void put(JsonObject root, String id, String field, List<JsonElement> items) {
        if (!root.has(KEY) || !root.get(KEY).isJsonObject()) {
            if (items == null) return;
            root.add(KEY, new JsonObject());
        }
        JsonObject all = root.getAsJsonObject(KEY);
        JsonObject saved = entry(root, id);
        JsonObject o = saved != null ? saved : new JsonObject();
        putSection(o, field, items);
        if (o.size() > 0) all.add(id, o);
        else all.remove(id);
        if (all.size() == 0) root.remove(KEY);
    }

    /**
     * 领 kit 后玩家末影箱的内容：kit 没设末影箱（null，从没编辑过）就保持原样；设过就整箱换成 kit 的，
     * 设成空箱的也算设过（会清空）。kit 那段不足 size 格的补 empty。
     */
    public static <T> List<T> enderAfterClaim(List<T> current, List<T> kitEnder, T empty) {
        if (kitEnder == null) return current;
        List<T> out = new ArrayList<>(current.size());
        for (int i = 0; i < current.size(); i++) out.add(i < kitEnder.size() ? kitEnder.get(i) : empty);
        return out;
    }

    public static final String NO = "no", NEXT_NO = "kitNextNo";
    /** 类别别名 → 类别键（leader / troop / freak / tier / custom，Kits.Category.of 认的键） */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("领袖", "leader"), Map.entry("leader", "leader"), Map.entry("l", "leader"),
            Map.entry("兵种", "troop"), Map.entry("troop", "troop"), Map.entry("t", "troop"),
            Map.entry("陌生人与怪胎", "freak"), Map.entry("怪胎", "freak"), Map.entry("freak", "freak"), Map.entry("f", "freak"),
            Map.entry("人物", "person"), Map.entry("person", "person"),
            Map.entry("pvp", "tier"), Map.entry("tier", "tier"), Map.entry("段位", "tier"),
            Map.entry("自建", "custom"), Map.entry("custom", "custom"), Map.entry("c", "custom"));
    public static final List<String> CUSTOM_ALIASES = List.of("自建", "custom", "c");

    /** 别名 → 类别键，不认识返回 null（英文不分大小写） */
    public static String categoryKey(String alias) {
        return alias == null ? null : ALIASES.get(alias.toLowerCase(Locale.ROOT));
    }

    public record Ref(String category, int number, String id) {}

    /**
     * 「兵种 4」「兵种 #4」「troop.4」→ 类别编号；带「:」的一个词 → 内置 id；其余返回 null。
     * 不查 kit 在不在（调用方查）
     */
    public static Ref parseRef(String text) {
        if (text == null) return null;
        String[] t = text.trim().split("\\s+");
        if (t.length == 1 && t[0].contains(".") && !t[0].contains(":")) t = t[0].split("\\.", 2);
        if (t.length == 2) {
            String cat = categoryKey(t[0]);
            int n = positive(t[1].startsWith("#") ? t[1].substring(1) : t[1]);
            return cat != null && n > 0 ? new Ref(cat, n, null) : null;
        }
        if (t.length != 1 || t[0].isEmpty()) return null;
        return t[0].contains(":") ? new Ref(null, 0, t[0]) : null;
    }

    private static int positive(String s) {
        if (s.isEmpty() || s.length() > 9 || !s.chars().allMatch(Character::isDigit)) return -1;
        int n = Integer.parseInt(s);
        return n > 0 ? n : -1;
    }

    /** 取一个新的自建编号并把 kitNextNo 往后推（删除不回收） */
    public static int takeNo(JsonObject root) {
        return takeNo(root, "kits", NEXT_NO);
    }

    /** 同一编号法用于别的自建表（design/player_layer_1213.md §2c）：holder 下 rows 数组的条目带 NO，next 存下一个编号 */
    public static int takeNo(JsonObject holder, String rows, String next) {
        int no = nextNo(holder, rows, next);
        if (no == Integer.MAX_VALUE) return 0;
        holder.addProperty(next, no + 1);
        return no;
    }

    /** 下一个自建编号：next 与现有最大号 + 1 取大（手改过存档也不撞号） */
    public static int nextNo(JsonObject holder, String rows, String nextKey) {
        int next = Math.max(1, customNumber(holder.get(nextKey)));
        if (holder.has(rows) && holder.get(rows).isJsonArray())
            for (JsonElement e : holder.getAsJsonArray(rows)) {
                if (e instanceof JsonObject o) {
                    int used = customNumber(o.get(NO));
                    next = Math.max(next, used == Integer.MAX_VALUE ? used : used + 1);
                }
            }
        return next;
    }

    /** rows 里编号为 no 的条目下标，没有为 -1 */
    public static int rowIndex(JsonArray rows, int no) {
        if (no <= 0) return -1;
        for (int i = 0; i < rows.size(); i++)
            if (rows.get(i) instanceof JsonObject row && customNumber(row.get(NO)) == no) return i;
        return -1;
    }

    public static int customNumber(JsonElement value) {
        if (!(value instanceof JsonPrimitive p) || p.isBoolean()) return 0;
        String s = p.getAsString();
        if (s.isEmpty() || s.length() > 10) return 0;
        long n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return 0;
            n = n * 10 + c - '0';
        }
        return n > Integer.MAX_VALUE ? 0 : (int) n;
    }

    /** 有个人覆盖的内置 kit id */
    public static List<String> overridden(JsonObject root) {
        return root.get(KEY) instanceof JsonObject all ? List.copyOf(all.keySet()) : List.of();
    }

    /** 整套恢复默认：背包与末影箱两段一起删 */
    public static void removeAll(JsonObject root, String id) {
        if (!(root.get(KEY) instanceof JsonObject all)) return;
        all.remove(id);
        if (all.isEmpty()) root.remove(KEY);
    }

    public static boolean hasOverride(JsonObject root, String id) {
        return entry(root, id) != null;
    }

}
