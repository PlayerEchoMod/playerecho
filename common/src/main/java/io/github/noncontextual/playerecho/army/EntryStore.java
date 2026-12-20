package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Ref;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.world.WorldState;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

public final class EntryStore {
    private EntryStore() {}

    public static final String ROWS = "rows", NEXT = "nextNo";
    private static final String NAME = "name", ICON = "icon", BASE = "base", HABITS = "habits", PREFS = "prefs", ALL = "all", SKILLS = "skills",
            NICK = "nick", NAMING = "naming", KIT = "kit", SKIN = "skin", STYLE = "style", PROFICIENCY = "proficiency",
            TOKEN_BOUND = "tokenBound", TOTEM_RECALL = "totemRecall";

    public record Table<T>(String type, String key, Function<JsonObject, T> decode, Function<T, JsonObject> encode) {}

    public static final Table<Styles.Style> STYLES = new Table<>("style", "styles", EntryStore::decodeStyle, EntryStore::encodeStyle);
    public static final Table<Proficiencies.Proficiency> PROFICIENCIES = new Table<>("proficiency", "proficiencies", EntryStore::decodeProficiency, EntryStore::encodeProficiency);
    public static final Table<BotEntries.Bot> BOTS = new Table<>("bot", "bots", EntryStore::decodeBot, EntryStore::encodeBot);

    public static final Table<JsonObject> KITS = raw(KIT, "kits"), SKINS = new Table<>(SKIN, "skins", EntryStore::decodeSkin, JsonObject::deepCopy),
            RULES = new Table<>(NAMING, "nameRules", EntryStore::decodeRule, JsonObject::deepCopy),
            PLANS = new Table<>("kitPlan", "kitPlans", row -> {
                KitRandom.plan(row);
                return row.deepCopy();
            }, JsonObject::deepCopy);
    static final List<Table<?>> TABLES = List.of(BOTS, STYLES, PROFICIENCIES, KITS, SKINS, RULES, PLANS);

    private static Table<JsonObject> raw(String type, String key) {
        return new Table<>(type, key, JsonObject::deepCopy, JsonObject::deepCopy);
    }

    interface Reference {
        String map(Table<?> target, String path, String ref);
    }

    static JsonObject references(Table<?> table, JsonObject value, Reference ref) {
        JsonObject row = value.deepCopy();
        if (table == BOTS) {
            if (row.has(NAMING)) row.addProperty(NAMING, ref.map(RULES, NAMING, str(row, NAMING)));
            for (var choice : List.of(KITS, SKINS))
                row.add(choice.type(), BotEntries.map(choice.type(), row.get(choice.type()), (path, id) -> ref.map(choice, path, id)));
            for (var target : List.of(STYLES, PROFICIENCIES))
                row.addProperty(target.type(), ref.map(target, target.type(), str(row, target.type())));
        } else if (table == STYLES || table == PLANS) row.addProperty(BASE, ref.map(table, BASE, str(row, BASE)));
        else if (table == KITS && row.has("random"))
            row.addProperty("random", ref.map(PLANS, "random", str(row, "random")));
        return row;
    }

    public record Row<T>(int no, T value) {
        public String ref() {
            return PresetCatalog.CUSTOM + no;
        }
    }

    static void checkName(String name) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("name is empty");
    }

    static void checkIcon(String icon) {
        if (icon != null && Identifier.tryParse(icon) == null) throw new IllegalArgumentException("icon: " + icon);
    }

    // ---------------- 纯函数（root = 存档根） ----------------

    /** 读得出的条目，按存档顺序；读坏的条目按 C20 记一次并跳过 */
    public static <T> List<Row<T>> list(JsonObject root, Table<T> t) {
        List<Row<T>> out = new ArrayList<>();
        JsonArray rows = rows(root, t);
        if (rows == null) return out;
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            int no = rows.get(i) instanceof JsonObject o ? KitStore.customNumber(o.get(KitStore.NO)) : 0;
            if (no > 0 && !seen.add(no)) {
                ModLog.dataFailure(t.key() + "[" + i + "]", new IllegalArgumentException("duplicate number " + no));
                continue;
            }
            T v = decode(t, rows.get(i), no, no == 0 ? t.key() + "[" + i + "]" : t.key() + "." + no);
            if (v != null) {
                String error = problem(root, t, no, v);
                if (error == null) out.add(new Row<>(no, v));
                else ModLog.dataFailure(t.key() + "." + no, new IllegalArgumentException(error));
            }
        }
        return out;
    }

    public static <T> String problem(JsonObject root, Table<T> t, int no, T value) {
        try {
            Set<String> path = new HashSet<>();
            path.add(t.key() + "#" + (no > 0 ? no : "new"));
            Lookup lookup = new Lookup(root);
            lookup.check(t, t.encode().apply(value), path);
            var chain = value instanceof Styles.Style s ? Styles.chainProblem(no > 0 ? PresetCatalog.CUSTOM + no : t.key() + "#new", s, lookup::style) : null;
            if (chain != null) throw new IllegalArgumentException(chain.message());
            return null;
        } catch (IllegalArgumentException bad) {
            return t.key() + "." + no + "." + bad.getMessage();
        }
    }

    /** One partition and one operation. References are keyed by target table and full id. */
    static final class Lookup {
        private final JsonObject root;
        private record Key(Table<?> table, String ref) {}
        private final Map<Key, Object> decoded = new LinkedHashMap<>();

        Lookup(JsonObject root) { this.root = root; }

        @SuppressWarnings("unchecked")
        <T> T custom(Table<T> table, String ref) {
            if (root == null || PresetCatalog.customNo(ref) == 0) return null;
            try {
                require(table, table.type(), ref, new HashSet<>());
                return (T) decoded.get(new Key(table, ref));
            } catch (IllegalArgumentException bad) {
                ModLog.dataFailure(table.key() + "." + ref, bad);
                return null;
            }
        }

        /** 非预设打法：custom: 查本分区，namespace:path 查数据包目录（§1.2，只查一处） */
        Styles.Style style(String ref) {
            return PresetCatalog.customNo(ref) > 0 ? custom(STYLES, ref) : PackDefs.style(ref);
        }

        void check(Table<?> table, JsonObject row, Set<String> path) {
            references(table, row, (target, field, ref) -> require(target, field, ref, path));
        }

        private String require(Table<?> target, String field, String ref, Set<String> path) {
            if (PresetCatalog.known(target.type(), ref)) return ref;
            var key = new Key(target, ref);
            if (decoded.containsKey(key)) return ref;
            int no = PresetCatalog.customNo(ref);
            String node = target.key() + "#" + no;
            JsonObject next = raw(root, target, no);
            int depth = target == PLANS ? KitRandom.MAX_CUSTOM_DEPTH : Styles.MAX_DEPTH; // 存打法时自身也在 path 里，与 Styles.chain 的 16 层派生同口径
            if (next == null || !path.add(node) || path.stream().filter(n -> n.startsWith(target.key() + "#")).count() > depth)
                throw new IllegalArgumentException(field + ": " + ref);
            try {
                Object value = target.decode().apply(next);
                if (target == KITS && root.get(KitRandom.KEY) instanceof JsonObject bindings && bindings.has(ref)) {
                    next = next.deepCopy();
                    next.add("random", bindings.get(ref));
                }
                check(target, next, path);
                decoded.put(key, value);
            } catch (RuntimeException bad) {
                throw new IllegalArgumentException(field + "." + bad.getMessage(), bad);
            } finally {
                path.remove(node);
            }
            return ref;
        }
    }

    static JsonObject raw(JsonObject root, Table<?> t, int no) {
        if (no <= 0) return null;
        JsonArray rows = rows(root, t);
        int i = rows == null ? -1 : KitStore.rowIndex(rows, no);
        return i < 0 ? null : rows.get(i).getAsJsonObject();
    }

    /** 新建，返回编号；引用有问题、这个键读坏了（不覆盖）或编号用尽为 0 */
    public static <T> int add(JsonObject root, Table<T> t, T value) {
        if (root.has(t.key()) && rows(root, t) == null || problem(root, t, 0, value) != null) return 0;
        JsonObject holder = holder(root, t);
        int no;
        do {
            no = KitStore.takeNo(holder, t == KITS ? t.key() : ROWS, t == KITS ? KitStore.NEXT_NO : NEXT);
        } while (no > 0 && usage(null, root, t, no).any());
        if (no == 0) return 0;
        rows(root, t).add(row(t, no, value));
        return no;
    }

    /**
     * 引用分桶（pecho_ui_1214 §2.3）：bots / kits 按来源条目去重，positions 按位置行去重，derived 只计直接派生款，configs 为绑定、替换和生成选择；
     * 只有 bots 沿反向 base 链一并计入。first = 首个来源路径，没有引用为 null
     */
    public record Usage(int bots, int kits, int positions, int derived, int configs, String first) {
        public boolean any() { return first != null; }

        /** 「在用中」筛选只看位置与配置 */
        public boolean placed() { return positions + configs > 0; }
    }

    public static boolean kitInUse(UUID owner, JsonObject root, int no) {
        return usage(owner, root, KITS, no).any();
    }

    public static Usage usage(UUID owner, Table<?> t, int no) {
        return usage(owner, WorldState.players().read(owner), t, no);
    }

    /** owner 为 null 时只看分区内的定义行（编号分配的悬空保护） */
    public static Usage usage(UUID owner, JsonObject root, Table<?> t, int no) {
        String id = PresetCatalog.CUSTOM + no;
        var buckets = new java.util.ArrayList<Map<String, String>>();
        for (int i = 0; i < 5; i++) buckets.add(new LinkedHashMap<>());
        Map<String, String> bots = buckets.get(0), kits = buckets.get(1), positions = buckets.get(2), derived = buckets.get(3), configs = buckets.get(4);
        Set<String> targets = new java.util.LinkedHashSet<>(List.of(id));
        if (t == STYLES || t == PLANS) {
            JsonArray rows = rows(root, t);
            for (boolean grew = true; grew && rows != null; ) {
                grew = false;
                for (JsonElement raw : rows)
                    if (raw instanceof JsonObject row && row.get(BASE) instanceof JsonPrimitive base && targets.contains(base.getAsString())) {
                        int child = KitStore.customNumber(row.get(KitStore.NO));
                        if (child > 0 && targets.add(PresetCatalog.CUSTOM + child)) grew = true;
                        if (id.equals(base.getAsString())) derived.put(t.key() + "#" + child, t.key() + "." + child + "." + BASE);
                    }
            }
        }
        for (Table<?> source : TABLES) {
            JsonArray rows = rows(root, source);
            if (rows == null) continue;
            for (int i = 0; i < rows.size(); i++) {
                JsonElement raw = rows.get(i);
                int from = raw instanceof JsonObject o ? KitStore.customNumber(o.get(KitStore.NO)) : 0;
                String where = source.key() + (from > 0 ? "." + from : "[" + i + "]");
                Map<String, String> bucket = source == BOTS ? bots : source == KITS ? kits : null;
                try {
                    references(source, raw.getAsJsonObject(), (target, field, ref) -> {
                        if (target == t && bucket != null && (source == BOTS ? targets.contains(ref) : id.equals(ref)))
                            bucket.putIfAbsent(source.key() + "#" + from, where + "." + field);
                        return ref;
                    });
                } catch (RuntimeException bad) {
                    if (raw.toString().contains("\"" + id + "\"")) configs.putIfAbsent(where, where + "（无法读取）");
                }
            }
        }
        if (t == PLANS && root.get(KitRandom.KEY) instanceof JsonObject bindings)
            for (var e : bindings.entrySet())
                if (e.getValue() instanceof JsonPrimitive p && id.equals(p.getAsString())) kits.putIfAbsent(KITS.key() + "#" + e.getKey(), KitRandom.KEY + "." + e.getKey());
        if (t == BOTS || t == KITS) {
            for (String key : List.of("factionTemplates", "factionOverrides", "bindings"))
                if (root.get(key) != null) walk(root.get(key), key, t.type(), id, positions, configs);
            if (owner != null) {
                for (String key : List.of("strikeSettings", "panelPresets", SquadTemplates.KEY))
                    if (!(key.equals(SquadTemplates.KEY) && t == BOTS && SquadTemplates.loaded(owner)) && WorldState.playerData(key, owner) != null)
                        walk(WorldState.playerData(key, owner), key, t.type(), id, positions, configs);
                if (t == BOTS) for (int k = SquadTemplates.references(owner, id); k > 0; k--) configs.putIfAbsent(SquadTemplates.KEY + "#" + k, SquadTemplates.KEY);
            }
        }
        String first = buckets.stream().flatMap(b -> b.values().stream()).findFirst().orElse(null);
        return new Usage(bots.size(), kits.size(), positions.size(), derived.size(), configs.size(), first);
    }

    /** 位置行（路径里有 positions[i]）按行去重，其余命中记为一份配置 */
    private static void walk(JsonElement element, String path, String type, String ref, Map<String, String> positions, Map<String, String> configs) {
        if (element instanceof JsonArray array) {
            for (int i = 0; i < array.size(); i++) walk(array.get(i), path + "[" + i + "]", type, ref, positions, configs);
            return;
        }
        if (!(element instanceof JsonObject row)) return;
        JsonPrimitive wanted = new JsonPrimitive(ref);
        boolean hit = wanted.equals(row.get(type)) || type.equals(BOTS.type()) && row.get("replace") instanceof JsonObject replace && replace.asMap().containsValue(wanted);
        if (hit) {
            int at = path.lastIndexOf("positions[");
            if (at >= 0) positions.putIfAbsent(path.substring(0, path.indexOf(']', at) + 1), path + "." + type);
            else configs.putIfAbsent(path, path);
        }
        for (var e : row.entrySet()) walk(e.getValue(), path + "." + e.getKey(), type, ref, positions, configs);
    }

    public static <T> List<Row<T>> list(UUID owner, Table<T> t) {
        return list(WorldState.players().read(owner), t);
    }

    /** 新建并落盘，返回编号；校验失败或写失败为 0，不消耗编号 */
    public static <T> int create(UUID owner, Table<T> t, T value) {
        int[] no = {0};
        return WorldState.players().edit(owner, root -> (no[0] = add(root, t, value)) > 0) ? no[0] : 0;
    }

    /** 整行改写，编号不变；条目不存在、校验失败或写失败为 false */
    public static <T> boolean save(UUID owner, Table<T> t, int no, T value) {
        return WorldState.players().edit(owner, root -> set(root, t, no, value));
    }

    static <T> boolean set(JsonObject root, Table<T> t, int no, T value) {
        JsonArray rows = rows(root, t);
        int i = rows == null || no <= 0 ? -1 : KitStore.rowIndex(rows, no);
        if (i < 0 || problem(root, t, no, value) != null) return false;
        rows.set(i, row(t, no, value));
        return true;
    }

    /** 删除一条自建定义：同一次写入内重查引用，有引用拒绝并返回首个来源路径；成功为 null */
    public static String delete(UUID owner, Table<?> t, int no) {
        String[] why = {"存档写入失败"};
        boolean ok = WorldState.players().edit(owner, root -> {
            JsonArray rows = rows(root, t);
            int i = rows == null || no <= 0 ? -1 : KitStore.rowIndex(rows, no);
            if (i < 0) {
                why[0] = "没有这个条目";
                return false;
            }
            Usage usage = usage(owner, root, t, no);
            if (usage.any()) {
                why[0] = usage.first();
                return false;
            }
            rows.remove(i);
            if (t == KITS && root.get(KitRandom.KEY) instanceof JsonObject bindings) {
                bindings.remove(PresetCatalog.CUSTOM + no);
                if (bindings.isEmpty()) root.remove(KitRandom.KEY);
            }
            if (t == KITS) KitRandom.putCells(root, PresetCatalog.CUSTOM + no, new JsonObject(), List.of());
            return true;
        });
        return ok ? null : why[0];
    }

    /** 绑定一套 kit（Kits.spawnRef）的随机方案；plan = null 解绑 */
    public static boolean bindPlan(UUID owner, String kit, String plan) {
        return WorldState.players().edit(owner, root -> {
            if (plan != null && !PresetCatalog.known(PLANS.type(), plan) && new Lookup(root).custom(PLANS, plan) == null) return false;
            // 方案页开着时 Kit 被删：不写悬空绑定（它会让方案永远显示在用、删不掉）
            if (plan != null && kit.startsWith(PresetCatalog.CUSTOM) && new Lookup(root).custom(KITS, kit) == null) return false;
            var bindings = root.get(KitRandom.KEY) instanceof JsonObject saved ? saved : new JsonObject();
            if (plan == null) bindings.remove(kit);
            else bindings.addProperty(kit, plan);
            if (bindings.isEmpty()) root.remove(KitRandom.KEY);
            else root.add(KitRandom.KEY, bindings);
            return true;
        });
    }

    /**
     * pecho_ui_1214 §7.1 Bot 与待入表的签名皮肤同一次写入：signed 非 null 时先按 value、signature 去重入 skins（行名 skinName）再写 Bot 的 skin；
     * no = 0 新建。返回编号；校验或写入失败为 0，不留皮肤行、不耗编号
     */
    public static int saveBot(UUID owner, int no, BotEntries.Bot bot, String skinName, JsonObject signed) {
        int[] out = {0};
        return WorldState.players().edit(owner, root -> {
            BotEntries.Bot value = bot;
            if (signed != null) {
                String ref = skin(root, skinName, signed);
                if (ref == null) return false;
                value = new BotEntries.Bot(bot.name(), bot.nick(), bot.namingRef(), bot.kit(), new JsonPrimitive(ref), bot.styleRef(), bot.proficiencyRef(), bot.traits());
            }
            out[0] = no == 0 ? add(root, BOTS, value) : set(root, BOTS, no, value) ? no : 0;
            return out[0] > 0;
        }) ? out[0] : 0;
    }

    static String skin(JsonObject root, String name, JsonObject signed) {
        for (var row : list(root, SKINS)) if (signed.equals(row.value().get("signed"))) return row.ref();
        JsonObject row = new JsonObject();
        row.addProperty(NAME, name);
        row.add("signed", signed.deepCopy());
        int no = add(root, SKINS, row);
        return no == 0 ? null : PresetCatalog.CUSTOM + no;
    }

    public static Players.Entries entries(net.minecraft.commands.CommandSourceStack src) {
        return Players.entries(src.getPlayer() == null ? null : src.getPlayer().getUUID());
    }

    static JsonObject holder(JsonObject root, Table<?> t) {
        if (t == KITS) {
            if (!root.has(t.key())) root.add(t.key(), new JsonArray());
            return root;
        }
        if (!root.has(t.key())) {
            JsonObject holder = new JsonObject();
            holder.addProperty("format", 1);
            holder.addProperty(NEXT, 1);
            holder.add(ROWS, new JsonArray());
            root.add(t.key(), holder);
        }
        return root.getAsJsonObject(t.key());
    }

    static JsonArray rows(JsonObject root, Table<?> t) {
        JsonElement holder = root.get(t.key());
        if (holder == null) return null;
        if (t == KITS && holder instanceof JsonArray array) return array;
        if (holder instanceof JsonObject o && version(o) && KitStore.customNumber(o.get(NEXT)) > 0 && o.get(ROWS) instanceof JsonArray rows) return rows;
        ModLog.dataFailure(t.key(), new IllegalArgumentException("invalid table"));
        return null;
    }

    static boolean version(JsonObject row) {
        return row.get("format") instanceof JsonPrimitive p && p.isNumber() && p.getAsString().equals("1");
    }

    static <T> JsonObject row(Table<T> t, int no, T value) {
        JsonObject row = t.encode().apply(value);
        row.addProperty(KitStore.NO, no);
        return row;
    }

    private static <T> T decode(Table<T> t, JsonElement raw, int no, String where) {
        try {
            if (!(raw instanceof JsonObject row)) throw new IllegalArgumentException("expected an object");
            if (no == 0) throw new IllegalArgumentException("invalid number");
            return t.decode().apply(row);
        } catch (RuntimeException bad) {
            ModLog.dataFailure(where, bad);
            return null;
        }
    }

    private static void head(JsonObject row, String name, String icon) {
        row.addProperty(NAME, name);
        if (icon != null) row.addProperty(ICON, icon);
    }

    static String str(JsonObject row, String key) {
        JsonElement e = row.get(key);
        if (e == null || e.isJsonNull()) return null;
        if (!(e instanceof JsonPrimitive p) || !p.isString()) throw new IllegalArgumentException(key + ": expected a string");
        return p.getAsString();
    }

    private static JsonObject object(JsonObject row, String key) {
        JsonElement e = row.get(key);
        if (e == null) return new JsonObject();
        if (!e.isJsonObject()) throw new IllegalArgumentException(key + ": expected an object");
        return e.getAsJsonObject();
    }

    private static JsonObject encodeStyle(Styles.Style s) {
        JsonObject row = new JsonObject();
        head(row, s.name(), s.icon());
        row.addProperty(BASE, s.base());
        if (!s.actions().isEmpty()) {
            JsonArray actions = new JsonArray();
            s.actions().forEach(actions::add);
            row.add("actions", actions);
        }
        if (!s.habits().isEmpty()) {
            JsonObject h = new JsonObject();
            s.habits().forEach(h::add);
            row.add(HABITS, h);
        }
        if (!s.prefs().isEmpty()) {
            JsonObject p = new JsonObject();
            s.prefs().forEach(p::addProperty);
            row.add(PREFS, p);
        }
        return row;
    }

    static List<String> actions(JsonObject row) {
        if (!row.has("actions")) return List.of();
        return row.getAsJsonArray("actions").asList().stream().map(e -> {
            if (!(e instanceof JsonPrimitive p) || !p.isString() || p.getAsString().isBlank()) throw new IllegalArgumentException("actions");
            return p.getAsString();
        }).toList();
    }

    private static Styles.Style decodeStyle(JsonObject row) {
        return new Styles.Style(str(row, NAME), str(row, ICON), str(row, BASE), styleHabits(row), stylePrefs(row), actions(row));
    }

    static Map<String, JsonElement> styleHabits(JsonObject row) {
        return object(row, HABITS).asMap();
    }

    static Map<String, Double> stylePrefs(JsonObject row) {
        Map<String, Double> prefs = new LinkedHashMap<>();
        object(row, PREFS).entrySet().forEach(e -> {
            if (!(e.getValue() instanceof JsonPrimitive p) || !p.isNumber()) throw new IllegalArgumentException(PREFS + "." + e.getKey());
            prefs.put(e.getKey(), p.getAsDouble());
        });
        return prefs;
    }

    private static JsonObject encodeProficiency(Proficiencies.Proficiency p) {
        JsonObject row = new JsonObject();
        head(row, p.name(), p.icon());
        row.add(BASE, p.base());
        if (p.all() != 0) row.addProperty(ALL, p.all());
        if (!p.skills().isEmpty()) {
            JsonObject s = new JsonObject();
            p.skills().forEach(s::addProperty);
            row.add(SKILLS, s);
        }
        return row;
    }

    private static Proficiencies.Proficiency decodeProficiency(JsonObject row) {
        Map<String, Integer> skills = new LinkedHashMap<>();
        object(row, SKILLS).entrySet().forEach(e -> skills.put(e.getKey(), integer(e.getValue())));
        return new Proficiencies.Proficiency(str(row, NAME), str(row, ICON), row.get(BASE), row.has(ALL) ? integer(row.get(ALL)) : 0, skills);
    }

    private static int integer(JsonElement value) {
        if (!(value instanceof JsonPrimitive p) || !p.isNumber()) throw new IllegalArgumentException("integer");
        return p.getAsBigDecimal().intValueExact();
    }

    private static JsonObject encodeBot(BotEntries.Bot b) {
        JsonObject row = new JsonObject();
        row.addProperty(NAME, b.name());
        if (b.nick() != null) row.addProperty(NICK, b.nick());
        if (b.namingRef() != null) row.addProperty(NAMING, b.namingRef().id());
        row.add(KIT, b.kit());
        row.add(SKIN, b.skin());
        row.addProperty(STYLE, b.styleRef().id());
        row.addProperty(PROFICIENCY, b.proficiencyRef().id());
        if (b.traits().tokenBound()) row.addProperty(TOKEN_BOUND, true);
        if (b.traits().totemRecall()) row.addProperty(TOTEM_RECALL, true);
        if (b.traits().icon() != null) row.addProperty(ICON, b.traits().icon());
        return row;
    }

    private static JsonObject decodeSkin(JsonObject row) {
        checkName(str(row, NAME));
        if (!(row.get("signed") instanceof JsonObject signed) || signed.size() != 2 || str(signed, "value") == null || str(signed, "signature") == null)
            throw new IllegalArgumentException("signed");
        return row.deepCopy();
    }

    private static JsonObject decodeRule(JsonObject row) {
        checkName(str(row, NAME));
        NameRules.rule("nameRules", object(row, "rule"));
        return row.deepCopy();
    }

    private static BotEntries.Bot decodeBot(JsonObject row) {
        return new BotEntries.Bot(str(row, NAME), str(row, NICK), Ref.of(str(row, NAMING)), row.get(KIT), row.get(SKIN), Ref.of(str(row, STYLE)), Ref.of(str(row, PROFICIENCY)),
                new BotEntries.Traits(flag(row, TOKEN_BOUND), flag(row, TOTEM_RECALL), str(row, ICON)));
    }

    private static boolean flag(JsonObject row, String key) {
        if (!row.has(key)) return false;
        if (!(row.get(key) instanceof JsonPrimitive p) || !p.isBoolean()) throw new IllegalArgumentException(key);
        return p.getAsBoolean();
    }
}
