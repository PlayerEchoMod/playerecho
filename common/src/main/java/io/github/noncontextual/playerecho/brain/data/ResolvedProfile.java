package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.HabitNumbers;
import io.github.noncontextual.playerecho.brain.core.Selector;
import io.github.noncontextual.playerecho.brain.core.Dist;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 沿 extends 链解析好的档案（docs/SKILLS.md §8.2）。habits 从 _base 到本档逐层深合并，子档覆盖父档的叶子；
 * prefs 不合并：每层先查 when / byWeapon / w，本层命中就整张用它，否则到父档再查；再乘各层表上的 mul。
 * 新布局（param_layers §1.1）的层是 兵种 → 时期 prefs → 阵营 → 全局，见 ContentRegistry.unit。
 */
public final class ResolvedProfile implements HabitView {
    public final String id;
    /** 本档在前，_base 在后 */
    public final List<String> chain;
    private final List<JsonObject> layers;
    private final JsonObject habits;
    private long revision;
    /** 调试覆盖（/playerecho unit <兵> pref）：偏好表键 → {候选 → 权重}，叠在解析结果上；每名兵的档案对象各一份 */
    private final Map<String, Map<String, Double>> prefOverrides = new java.util.HashMap<>();

    ResolvedProfile(String id, List<String> chain, List<JsonObject> layers) {
        this.id = id;
        this.chain = Collections.unmodifiableList(chain);
        this.layers = layers;
        JsonObject h = new JsonObject();
        for (int i = layers.size() - 1; i >= 0; i--) {
            JsonObject layer = layers.get(i);
            if (layer.has("habits")) merge(h, layer.getAsJsonObject("habits"));
        }
        retire(h, id);
        this.habits = h;
    }

    /** 退役的习惯（player_layer_1213 §5 第 1 条：快捷栏不排序，hotbar.layout 不再有）：数据里还写着的（层里的叶子或 draw 项、个体卡、规格、调试改）记一次 C20 并忽略 */
    static final java.util.Set<String> RETIRED = java.util.Set.of("hotbar.layout");

    private static void retire(JsonObject h, String where) {
        for (String path : RETIRED) {
            int dot = path.lastIndexOf('.');
            if (!(h.get(path.substring(0, dot)) instanceof JsonObject node)) continue;
            String leaf = path.substring(dot + 1);
            boolean hit = node.remove(leaf) != null;
            if (node.get("draw") instanceof JsonObject draw) {
                hit |= draw.remove(leaf) != null;
                if (draw.entrySet().stream().noneMatch(e -> DistJson.isDist(e.getValue()))) node.remove("draw");
            }
            if (node.size() == 0) h.remove(path.substring(0, dot));
            if (hit) retired(where, path);
        }
    }

    private static boolean retired(String where, String path) {
        if (!RETIRED.contains(path)) return false;
        io.github.noncontextual.playerecho.brain.core.ModLog.dataFailure("habits " + where + " " + path,
                new IllegalArgumentException(path + " is retired and ignored (player_layer_1213 §5)"));
        return true;
    }

    private ResolvedProfile(ResolvedProfile base, JsonObject habits) {
        this.id = base.id;
        this.chain = base.chain;
        this.layers = base.layers;
        this.habits = habits;
    }

    /** 层顶的键（pyramid、jitter、floor…）：取最上面写了它的一层；都没写返回 null */
    public JsonElement top(String key) {
        for (JsonObject layer : layers) if (layer.has(key)) return layer.get(key);
        return null;
    }

    /** 各层（兵种 → 时期 prefs → 阵营 → 全局）原样，只读：熟练度 add 要逐层相加，不能只取最上面一层 */
    public List<JsonObject> layers() {
        return Collections.unmodifiableList(layers);
    }

    /** 合并后的习惯树副本 */
    public JsonObject habitTree() {
        return habits.deepCopy();
    }

    public long revision() { return revision; }

    /** 同一档案（prefs、链不变），习惯树换成 habits：一名兵抽完 perUnit 之后的结果（§8.6） */
    public ResolvedProfile withHabits(JsonObject habits) {
        return new ResolvedProfile(this, habits);
    }

    /** 命名权重覆盖叠在阵营 / 兵种之上，仍由同一个 prefs.mul 与习惯解析器处理。 */
    public ResolvedProfile withOverlay(JsonObject overlay) {
        var next = new java.util.ArrayList<JsonObject>();
        next.add(overlay);
        next.addAll(layers);
        return new ResolvedProfile(id, chain, next);
    }

    /**
     * 偏好键：table = null 作用于全组（组.做法），否则只乘命中这张表时的结果：w、byWeapon.&lt;武器&gt;、when[&lt;if 按键排序的紧凑 JSON&gt;]
     * （组.w.做法、组.byWeapon.键.做法、组.when[条件].做法）；组可以是带点的路径，如 phase.ascend
     */
    public record PrefKey(String group, String table, String candidate) {
        public static PrefKey parse(String key) {
            int when = key.indexOf(".when[");
            if (when > 0) {
                int close = key.lastIndexOf("].");
                if (close < when || close + 2 >= key.length()) throw new IllegalArgumentException("pref: " + key);
                return new PrefKey(key.substring(0, when), key.substring(when + 1, close + 1), key.substring(close + 2));
            }
            String[] seg = key.split("\\.", -1);
            int n = seg.length;
            if (n < 2 || java.util.Arrays.stream(seg).anyMatch(String::isEmpty)) throw new IllegalArgumentException("pref must be group.candidate: " + key);
            if (n >= 3 && seg[n - 2].equals("w")) return new PrefKey(String.join(".", java.util.Arrays.copyOf(seg, n - 2)), "w", seg[n - 1]);
            if (n >= 4 && seg[n - 3].equals("byWeapon"))
                return new PrefKey(String.join(".", java.util.Arrays.copyOf(seg, n - 3)), "byWeapon." + seg[n - 2], seg[n - 1]);
            return new PrefKey(String.join(".", java.util.Arrays.copyOf(seg, n - 1)), null, seg[n - 1]);
        }
    }

    /** 偏好倍率写成一层：全组 {"prefs": {组: {"mul": {做法: 倍率}}}}，单表 {"prefs": {组: {"mulAt": {表: {做法: 倍率}}}}}；没有倍率为 null */
    public static JsonObject mulOverlay(Map<String, Double> mul) {
        if (mul == null || mul.isEmpty()) return null;
        JsonObject root = new JsonObject(), top = new JsonObject();
        root.add("prefs", top);
        new java.util.TreeMap<>(mul).forEach((key, x) -> {
            PrefKey k = PrefKey.parse(key);
            JsonObject at = top;
            for (String seg : k.group().split("\\.")) {
                if (!at.has(seg)) at.add(seg, new JsonObject());
                at = at.getAsJsonObject(seg);
            }
            at = child(at, k.table() == null ? "mul" : "mulAt");
            if (k.table() != null) at = child(at, k.table());
            at.addProperty(k.candidate(), x);
        });
        return root;
    }

    private static JsonObject child(JsonObject at, String key) {
        if (!at.has(key)) at.add(key, new JsonObject());
        return at.getAsJsonObject(key);
    }

    /** 链上是否有这张偏好表（table = null 为整组） */
    public boolean hasPrefTable(String group, String table) {
        for (JsonObject layer : layers) {
            JsonObject t = table(layer, group);
            if (t == null) continue;
            if (table == null || tables(t).contains(table)) return true;
        }
        return false;
    }

    private static java.util.List<String> tables(JsonObject table) {
        var out = new java.util.ArrayList<String>();
        if (table.has("w")) out.add("w");
        if (table.has("byWeapon")) for (String k : table.getAsJsonObject("byWeapon").keySet()) out.add("byWeapon." + k);
        if (table.has("when")) for (JsonElement c : table.getAsJsonArray("when")) out.add(when(c.getAsJsonObject().getAsJsonObject("if")));
        return out;
    }

    private static String when(JsonObject cond) {
        JsonObject sorted = new JsonObject();
        new java.util.TreeMap<>(cond.asMap()).forEach(sorted::add);
        return "when[" + sorted + "]";
    }

    /** 抽完习惯之后再叠偏好倍率（mulOverlay）：层多最上面一层，习惯树原样保留 */
    public ResolvedProfile withMul(Map<String, Double> mul) {
        JsonObject o = mulOverlay(mul);
        return o == null ? this : withOverlay(o).withHabits(habits);
    }

    private static void merge(JsonObject into, JsonObject from) {
        for (Map.Entry<String, JsonElement> e : from.entrySet()) {
            JsonElement old = into.get(e.getKey());
            // 数值习惯整条 set（param_layers §1.2）：带 value / perUnit / dist 的对象整个替换上层，不逐键深合并
            if (old != null && old.isJsonObject() && !ContentRegistry.leaf(e.getValue())) {
                merge(old.getAsJsonObject(), e.getValue().getAsJsonObject());
            } else {
                into.add(e.getKey(), e.getValue().deepCopy());
            }
        }
    }

    /**
     * 调试用（/playerecho unit <兵> habit）：把一个已有的数值习惯叶子改成 v，只改这名兵抽完的这棵树；{value, …} 形态改 value。
     * 路径不存在或不是数值时抛 IllegalArgumentException；退役的习惯记 C20 后忽略
     */
    public void override(String path, double v) {
        override(path, new JsonPrimitive(v));
    }

    /**
     * 出兵时在别的随机流上抽完的习惯写回（0.6.0：attack.allyAvoid 这类加在已有抽签序列之外的项）：叶子是分布对象也直接换成抽到的数。
     * 父路径不存在时抛 IllegalArgumentException
     */
    public void set(String path, double v) {
        forget();
        int dot = path.lastIndexOf('.');
        JsonElement parent = dot < 0 ? habits : habit(path.substring(0, dot));
        if (parent == null || !parent.isJsonObject()) throw new IllegalArgumentException("no habit parent: " + path);
        parent.getAsJsonObject().add(path.substring(dot + 1), new JsonPrimitive(v));
        revision++;
    }

    /** 调试用：把一个已有的字符串习惯叶子（类别型抽完的值，如 heal.moveWhileEating）改成 v；路径不存在或不是字符串时抛 IllegalArgumentException，退役的习惯记 C20 后忽略 */
    public void override(String path, String v) {
        override(path, new JsonPrimitive(v));
    }

    private void override(String path, JsonPrimitive value) {
        if (retired(id, path)) return;
        JsonElement leaf = habit(path);
        if (leaf instanceof JsonPrimitive p && p.isBoolean() && ("true".equals(value.getAsString()) || "false".equals(value.getAsString())))
            value = new JsonPrimitive(value.getAsBoolean());
        else if (!(leaf instanceof JsonPrimitive p) || (value.isNumber() ? !p.isNumber() : !p.isString()))
            throw new IllegalArgumentException("not a " + (value.isNumber() ? "numeric" : "string") + " habit: " + path);
        pinned.add(path);
        int dot = path.lastIndexOf('.');
        JsonElement parent = dot < 0 ? habits : habit(path.substring(0, dot));
        String last = path.substring(dot + 1);
        if (parent instanceof JsonArray array) array.set(Integer.parseInt(last), value);
        else if (parent.getAsJsonObject().get(last) instanceof JsonObject wrapper) wrapper.add("value", value);
        else parent.getAsJsonObject().add(last, value);
        forget();
        revision++;
    }

    /**
     * habit(path) 的结果缓存（AC-PERF-2：每兵每 tick 几百次按路径查习惯，split + 逐段 JsonObject.get 占服务端线程约 1.5%）。
     * 习惯树在 withHabits 之后只经 override / set 改（它们清缓存）；habitTree() 给的是副本。
     */
    private JsonElement[] leaves = {};
    /** 数值叶子解析好的值；NaN = 没解析过或不是数 */
    private double[] nums = {};
    /** 路径 → 编号，全部角色共用：每名兵只存数组，查一次编号就直接取数 */
    private static final Map<String, Integer> IDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static int id(String path) {
        Integer i = IDS.get(path);
        return i != null ? i : IDS.computeIfAbsent(path, k -> NEXT.getAndIncrement());
    }

    private static final java.util.concurrent.atomic.AtomicInteger NEXT = new java.util.concurrent.atomic.AtomicInteger();

    private void forget() {
        leaves = new JsonElement[0];
        nums = new double[0];
    }

    /** 数值叶子；不是数为 NaN */
    private double number(String path) {
        int i = id(path);
        double[] known = nums;
        if (i < known.length && known[i] == known[i]) return known[i];
        if (!(habit(path) instanceof JsonPrimitive p) || !p.isNumber()) return Double.NaN;
        double v = p.getAsDouble();
        if (i >= known.length) {
            int from = known.length;
            known = java.util.Arrays.copyOf(known, Math.max(i + 1, NEXT.get()) + 32);
            java.util.Arrays.fill(known, from, known.length, Double.NaN);
        }
        known[i] = v;
        nums = known;
        return v;
    }

    private static final JsonElement MISSING = new JsonPrimitive("<missing habit>");

    /** 点分路径取习惯叶子；数字段取数组下标；{value, …} 形态取 value */
    public JsonElement habit(String path) {
        int i = id(path);
        JsonElement[] known = leaves;
        JsonElement e = i < known.length ? known[i] : null;
        if (e == null) {
            e = lookup(path);
            if (e == null) e = MISSING;
            if (i >= known.length) known = java.util.Arrays.copyOf(known, Math.max(i + 1, NEXT.get()) + 32);
            known[i] = e;
            leaves = known;
        }
        return e == MISSING ? null : e;
    }

    /** 调试覆盖写过的路径：完全体也照覆盖值 */
    private final java.util.Set<String> pinned = new java.util.HashSet<>();

    private boolean perfect() {
        return number(tree("tier.perfect")) > 0 || Perfect.on(number(tree("tier.base")));
    }

    private static double number(JsonElement e) {
        return e instanceof JsonPrimitive p && p.isNumber() ? p.getAsDouble() : 0;
    }

    private JsonElement lookup(String path) {
        Object neutral = Perfect.NEUTRAL.get(path);
        if (neutral != null && !pinned.contains(path) && perfect() && !(Perfect.CANON.contains(path) && number(tree("mace.canon")) > 0)) return neutral instanceof Number n ? new JsonPrimitive(n) : new JsonPrimitive((String) neutral);
        return tree(path);
    }

    private JsonElement tree(String path) {
        JsonElement cur = habits;
        for (String seg : path.split("\\.")) {
            if (cur == null) return null;
            if (cur.isJsonObject()) cur = cur.getAsJsonObject().get(seg);
            else if (cur.isJsonArray() && seg.chars().allMatch(Character::isDigit)) {
                JsonArray a = cur.getAsJsonArray();
                int i = Integer.parseInt(seg);
                cur = i < a.size() ? a.get(i) : null;
            } else return null;
        }
        if (cur != null && cur.isJsonObject() && cur.getAsJsonObject().has("value")) cur = cur.getAsJsonObject().get("value");
        return cur;
    }

    @Override
    public double num(String path, double fallback) {
        double v = number(path);
        return v == v ? v : fallback;
    }

    @Override
    public double required(String path) {
        double v = number(path);
        return v == v ? v : HabitNumbers.builtInDefault(path);
    }

    @Override
    public Dist dist(String path) {
        JsonElement e = habit(path);
        return e == null ? null : DistJson.parse(e);
    }

    @Override
    public String str(String path, String fallback) {
        JsonElement e = habit(path);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
    }

    /**
     * 当前情境的偏好权重表；key 为 "engage" 这类情境名或 "phase.ascend" 这类阶段槽。
     * buckets 是桶变量当前值（weapon 也在里面）；整条链都没写返回空表 = 候选均匀。
     */
    public Map<String, Double> prefs(String key, Map<String, ?> buckets) {
        Map<String, Double> out = Map.of();
        String hit = null;
        for (JsonObject layer : layers) {
            JsonObject table = table(layer, key);
            if (table == null) continue;
            hit = pick(table, buckets);
            if (hit != null) {
                out = share(weights(at(table, hit)), shareOf(table, buckets));
                break;
            }
        }
        // 各层表上的 mul（param_layers §1.2）：只乘已有的候选，不把没写的候选变出来
        if (!out.isEmpty()) {
            Map<String, Double> m = null;
            for (JsonObject layer : layers) {
                JsonObject table = table(layer, key);
                if (table == null) continue;
                for (JsonObject mul : new JsonObject[]{table.get("mul") instanceof JsonObject all ? all : null,
                        table.get("mulAt") instanceof JsonObject at && at.get(hit) instanceof JsonObject one ? one : null}) {
                    if (mul == null) continue;
                    if (m == null) m = new LinkedHashMap<>(out);
                    for (Map.Entry<String, JsonElement> e : mul.entrySet())
                        m.computeIfPresent(e.getKey(), (cand, v) -> v * e.getValue().getAsDouble());
                }
            }
            if (m != null) out = m;
        }
        // 每兵倍数（AC-WEIGHT-4，出兵时 ChoiceDraw 抽的 prefsUnit.<表>.<候选>）；调试覆盖不乘
        if (!out.isEmpty() && habits.has("prefsUnit")) {
            Map<String, Double> j = new LinkedHashMap<>(out);
            j.replaceAll((cand, v) -> v * num("prefsUnit." + key + "." + cand, 1));
            out = j;
        }
        Map<String, Double> o = prefOverrides.get(key);
        if (o == null) return out;
        Map<String, Double> merged = new LinkedHashMap<>(out);
        merged.putAll(o);
        return merged;
    }

    /** 一张可能命中的偏好表：hit 同 PrefKey.table（w、byWeapon.键、when[条件]），base = 首个含它的层的权重，mul = 各层 mul 与 mulAt[hit] 的合乘（只乘已有候选） */
    public record PrefTable(String hit, Map<String, Double> base, Map<String, Double> mul) {}

    /** 预览（pecho_ui_1214 §5）：key 这组沿链按 pick 的命中顺序（每层 when 行序 → byWeapon → w，有 w 的层之下不可达）列出各表；不抽、不看情境和 share */
    public java.util.List<PrefTable> prefTables(String key) {
        var hits = new LinkedHashMap<String, JsonObject>();
        for (JsonObject layer : layers) {
            JsonObject table = table(layer, key);
            if (table == null) continue;
            if (table.has("when")) for (JsonElement c : table.getAsJsonArray("when")) hits.putIfAbsent(when(c.getAsJsonObject().getAsJsonObject("if")), table);
            if (table.has("byWeapon")) for (var e : table.getAsJsonObject("byWeapon").entrySet())
                if (e.getValue().isJsonObject()) hits.putIfAbsent("byWeapon." + e.getKey(), table);
            if (table.has("w")) {
                hits.putIfAbsent("w", table);
                break;
            }
        }
        var out = new java.util.ArrayList<PrefTable>();
        hits.forEach((hit, table) -> {
            Map<String, Double> base = weights(at(table, hit)), mul = new LinkedHashMap<>();
            for (JsonObject layer : layers) {
                JsonObject t = table(layer, key);
                if (t == null) continue;
                for (JsonObject m : new JsonObject[]{t.get("mul") instanceof JsonObject all ? all : null,
                        t.get("mulAt") instanceof JsonObject at && at.get(hit) instanceof JsonObject one ? one : null}) {
                    if (m == null) continue;
                    for (Map.Entry<String, JsonElement> e : m.entrySet())
                        if (base.containsKey(e.getKey())) mul.merge(e.getKey(), e.getValue().getAsDouble(), (a, b) -> a * b);
                }
            }
            out.add(new PrefTable(hit, java.util.Collections.unmodifiableMap(base), java.util.Collections.unmodifiableMap(mul)));
        });
        return out;
    }

    /** 这张偏好表沿链各层、各桶（w / when / byWeapon）里出现过的候选名，按首次出现的顺序 */
    public java.util.Set<String> prefCandidates(String key) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (JsonObject layer : layers) {
            JsonObject table = table(layer, key);
            if (table == null) continue;
            if (table.has("w")) out.addAll(table.getAsJsonObject("w").keySet());
            if (table.has("when")) for (JsonElement c : table.getAsJsonArray("when")) out.addAll(c.getAsJsonObject().getAsJsonObject("w").keySet());
            for (String f : new String[]{"byWeapon"}) {
                if (!table.has(f)) continue;
                for (Map.Entry<String, JsonElement> e : table.getAsJsonObject(f).entrySet())
                    if (e.getValue().isJsonObject()) out.addAll(e.getValue().getAsJsonObject().keySet());
            }
        }
        return out;
    }

    /** 调试用（/playerecho unit <兵> pref）：这张偏好表里 candidate 的权重改成 w，不论命中 when / byWeapon 哪张都生效 */
    public void overridePref(String key, String candidate, double w) {
        if (w < 0 || !Double.isFinite(w)) throw new IllegalArgumentException("weight must be ≥ 0: " + w);
        prefOverrides.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(candidate, w);
        revision++;
    }

    /** 该偏好表的重新归一方式：与 prefs 一样取链上第一张表，表里没写 renorm 时为 nested（§14 第 6 条裁决） */
    public Selector.Renorm renorm(String key) {
        for (JsonObject layer : layers) {
            JsonObject table = table(layer, key);
            if (table == null || !(table.has("w") || table.has("when") || table.has("byWeapon"))) continue;
            return table.has("renorm") ? Selector.Renorm.valueOf(table.get("renorm").getAsString().toUpperCase(Locale.ROOT)) : Selector.Renorm.NESTED;
        }
        return Selector.Renorm.NESTED;
    }

    private static JsonObject table(JsonObject layer, String key) {
        JsonElement cur = layer.get("prefs");
        for (String seg : key.split("\\.")) {
            if (cur == null || !cur.isJsonObject()) return null;
            cur = cur.getAsJsonObject().get(seg);
        }
        return cur != null && cur.isJsonObject() ? cur.getAsJsonObject() : null;
    }

    /** 命中的表：w、byWeapon.&lt;武器&gt; 或 when[条件]；都不中为 null */
    private static String pick(JsonObject table, Map<String, ?> buckets) {
        if (table.has("when")) {
            for (JsonElement c : table.getAsJsonArray("when")) {
                JsonObject o = c.getAsJsonObject();
                if (matches(o.getAsJsonObject("if"), buckets)) return when(o.getAsJsonObject("if"));
            }
        }
        if (sub(table, "byWeapon", buckets.get("weapon")) != null) return "byWeapon." + buckets.get("weapon");
        return table.has("w") ? "w" : null;
    }

    private static JsonObject at(JsonObject table, String hit) {
        if (hit.equals("w")) return table.getAsJsonObject("w");
        if (hit.startsWith("byWeapon.")) return table.getAsJsonObject("byWeapon").getAsJsonObject(hit.substring("byWeapon.".length()));
        for (JsonElement c : table.getAsJsonArray("when"))
            if (when(c.getAsJsonObject().getAsJsonObject("if")).equals(hit)) return c.getAsJsonObject().getAsJsonObject("w");
        throw new IllegalStateException(hit);
    }

    /** 命中的 when 行的 share 段（没有为 null）：{habit, a, b}，见 {@link #share} */
    private static JsonObject shareOf(JsonObject table, Map<String, ?> buckets) {
        if (!table.has("when")) return null;
        for (JsonElement c : table.getAsJsonArray("when")) {
            JsonObject o = c.getAsJsonObject();
            if (matches(o.getAsJsonObject("if"), buckets)) return o.has("share") ? o.getAsJsonObject("share") : null;
        }
        return null;
    }

    /**
     * 行内两项按本兵习惯重分（拟真 R1，design/sword_realism.md）：a : b = p : 1 − p，两项之和不变；习惯缺省或不在 [0, 1] 时照表。
     * 每兵倍数（prefsUnit）在这之后照乘
     */
    private Map<String, Double> share(Map<String, Double> w, JsonObject spec) {
        if (spec == null) return w;
        String a = spec.get("a").getAsString(), b = spec.get("b").getAsString();
        double p = num(spec.get("habit").getAsString(), Double.NaN);
        if (!(p >= 0 && p <= 1) || !w.containsKey(a) || !w.containsKey(b)) return w;
        double sum = w.get(a) + w.get(b);
        // 已是这个比例（最好的兵钉 0.7 = 表）原样返回，1 − p 的舍入不改表里的数
        if (w.get(a) == sum * p) return w;
        w.put(a, sum * p);
        w.put(b, sum * (1 - p));
        return w;
    }

    private static JsonObject sub(JsonObject table, String field, Object key) {
        if (key == null || !table.has(field)) return null;
        JsonElement e = table.getAsJsonObject(field).get(key.toString());
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static boolean matches(JsonObject cond, Map<String, ?> buckets) {
        for (Map.Entry<String, JsonElement> e : cond.entrySet()) {
            Object v = buckets.get(e.getKey());
            if (v == null) return false;
            JsonPrimitive want = e.getValue().getAsJsonPrimitive();
            if (!(want.isBoolean() ? want.getAsBoolean() == Boolean.parseBoolean(v.toString()) : want.getAsString().equals(v.toString()))) return false;
        }
        return true;
    }

    private static Map<String, Double> weights(JsonObject w) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : w.entrySet()) {
            JsonElement v = e.getValue();
            if (v.isJsonObject()) v = v.getAsJsonObject().get("value");
            out.put(e.getKey(), v.getAsDouble());
        }
        return out;
    }
}
