package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.HabitNumbers;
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
 * prefs 不合并：取最上面写了 w 的一层整张用它，再乘各层表上的 mul。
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

    /** 偏好键「组.做法」；组可以是带点的路径，如 phase.ascend。旧写法「组.w.做法」读成同一个键 */
    public record PrefKey(String group, String candidate) {
        public static PrefKey parse(String key) {
            String[] seg = key.split("\\.", -1);
            int n = seg.length;
            if (n < 2 || java.util.Arrays.stream(seg).anyMatch(String::isEmpty)) throw new IllegalArgumentException("pref must be group.candidate: " + key);
            return new PrefKey(String.join(".", java.util.Arrays.copyOf(seg, n >= 3 && seg[n - 2].equals("w") ? n - 2 : n - 1)), seg[n - 1]);
        }

        @Override public String toString() {
            return group + "." + candidate;
        }
    }

    /** 偏好倍率写成一层：{"prefs": {组: {"mul": {做法: 倍率}}}}；没有倍率为 null */
    public static JsonObject mulOverlay(Map<String, Double> mul) {
        if (mul == null || mul.isEmpty()) return null;
        JsonObject root = new JsonObject(), top = new JsonObject();
        root.add("prefs", top);
        new java.util.TreeMap<>(mul).forEach((key, x) -> {
            PrefKey k = PrefKey.parse(key);
            JsonObject at = top;
            for (String seg : k.group().split("\\.")) at = child(at, seg);
            child(at, "mul").addProperty(k.candidate(), x);
        });
        return root;
    }

    private static JsonObject child(JsonObject at, String key) {
        if (!at.has(key)) at.add(key, new JsonObject());
        return at.getAsJsonObject(key);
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

    /** 这一组的偏好权重；key 为 "engage" 这类组名或 "phase.ascend" 这类阶段槽。整条链都没写返回空表 = 候选均匀 */
    public Map<String, Double> prefs(String key) {
        Map<String, Double> out = base(key, this);
        prefMul(key).forEach((cand, x) -> out.computeIfPresent(cand, (k, v) -> v * x));
        // 每兵倍数（AC-WEIGHT-4，出兵时 ChoiceDraw 抽的 prefsUnit.<表>.<候选>）；调试覆盖不乘
        if (habits.has("prefsUnit")) out.replaceAll((cand, v) -> v * num("prefsUnit." + key + "." + cand, 1));
        Map<String, Double> o = prefOverrides.get(key);
        if (o != null) out.putAll(o);
        return out;
    }

    /** 最上面写了 w 的一层，share 按 habits 分；都没写为空表 */
    private Map<String, Double> base(String key, HabitView habits) {
        for (JsonObject layer : layers) {
            JsonObject table = table(layer, key);
            if (table != null && table.has("w")) return share(weights(table.getAsJsonObject("w")), table.getAsJsonObject("share"), habits);
        }
        return new LinkedHashMap<>();
    }

    /** 各层表上 mul 的合乘（param_layers §1.2）：只乘 w 里已有的候选，不把没写的候选变出来 */
    private Map<String, Double> prefMul(String key) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (JsonObject layer : layers) {
            JsonObject table = table(layer, key);
            if (table != null && table.has("mul"))
                table.getAsJsonObject("mul").entrySet().forEach(e -> out.merge(e.getKey(), e.getValue().getAsDouble(), (a, b) -> a * b));
        }
        return out;
    }

    /** 预览（pecho_ui_1214 §5）：一个做法的基础权重 w 与各层 mul 的合乘；share 按习惯分布的中心分，不抽 */
    public record Pref(double base, double mul) {}

    public Map<String, Pref> prefPreview(String key) {
        Map<String, Double> mul = prefMul(key);
        Map<String, Pref> out = new LinkedHashMap<>();
        base(key, new HabitCentre(this)).forEach((cand, w) -> out.put(cand, new Pref(w, mul.getOrDefault(cand, 1.0))));
        return out;
    }

    /** 这张偏好表沿链各层 w 里出现过的候选名，按首次出现的顺序 */
    public java.util.Set<String> prefCandidates(String key) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (JsonObject layer : layers) {
            JsonObject table = table(layer, key);
            if (table != null && table.has("w")) out.addAll(table.getAsJsonObject("w").keySet());
        }
        return out;
    }

    /** 调试用（/playerecho unit <兵> pref）：这张偏好表里 candidate 的权重改成 w */
    public void overridePref(String key, String candidate, double w) {
        if (w < 0 || !Double.isFinite(w)) throw new IllegalArgumentException("weight must be ≥ 0: " + w);
        prefOverrides.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(candidate, w);
        revision++;
    }

    /** 这组偏好在人群中心的值（使用代价的参考）：全局层的 w，share 按习惯分布的中心分，不乘各层与每兵倍数 */
    public Map<String, Double> prefCentre(String key) {
        JsonObject table = table(layers.get(layers.size() - 1), key);
        return table == null || !table.has("w") ? Map.of() : share(weights(table.getAsJsonObject("w")), table.getAsJsonObject("share"), new HabitCentre(this));
    }

    private static JsonObject table(JsonObject layer, String key) {
        JsonElement cur = layer.get("prefs");
        for (String seg : key.split("\\.")) {
            if (cur == null || !cur.isJsonObject()) return null;
            cur = cur.getAsJsonObject().get(seg);
        }
        return cur != null && cur.isJsonObject() ? cur.getAsJsonObject() : null;
    }

    /**
     * 表内两项按习惯重分（share 段 {habit, a, b}；拟真 R1，design/sword_realism.md）：a : b = p : 1 − p，两项之和不变；习惯缺省或不在 [0, 1] 时照表。
     * 每兵倍数（prefsUnit）在这之后照乘
     */
    private static Map<String, Double> share(Map<String, Double> w, JsonObject spec, HabitView habits) {
        if (spec == null) return w;
        String a = spec.get("a").getAsString(), b = spec.get("b").getAsString();
        double p = habits.num(spec.get("habit").getAsString(), Double.NaN);
        if (!(p >= 0 && p <= 1) || !w.containsKey(a) || !w.containsKey(b)) return w;
        double sum = w.get(a) + w.get(b);
        w.put(a, sum * p);
        w.put(b, sum * (1 - p));
        return w;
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
