package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonElement;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.PerRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.unit.UnitSpec;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/** 打法（design/player_layer_1213.md §2c、§4a）：习惯（habits）与偏好（prefs）成套 */
public final class Styles {
    private Styles() {}

    /** 自建打法串着 base 最多几层（防环） */
    static final int MAX_DEPTH = 16;
    private static final PerRegistry<Map<String, JsonElement>> DEFAULT_HABITS = new PerRegistry<>(ContentRegistry::defaultHabits);
    /** 已登记的打法动作：只决定时机（Abilities.ACTIONS、GlideCall.ACTION），不给资格 */
    public static final Set<String> ACTIONS = actions();

    private static Set<String> actions() {
        var out = new java.util.LinkedHashSet<>(io.github.noncontextual.playerecho.kits.Abilities.ACTIONS.keySet());
        out.add(io.github.noncontextual.playerecho.deploy.GlideCall.ACTION);
        return Set.copyOf(out);
    }
    private static final String OPENER = "mace.opener.";

    /**
     * 自建：base = 打法引用（preset: / custom:，自建必须从一份打法复制），habits = 有默认值的习惯覆盖项：固定值（数或类别名）或 DistJson，
     * prefs = 「组.做法」→ 倍率（≥ 0）
     */
    public record Style(String name, String icon, String base, Map<String, JsonElement> habits, Map<String, Double> prefs, List<String> actions) {
        public Style {
            actions = checkedActions(actions);
            EntryStore.checkName(name);
            EntryStore.checkIcon(icon);
            if (!PresetCatalog.isRef(base)) throw new IllegalArgumentException("base must be a style ref: " + base);
            habits = checkedHabits(habits);
            prefs = checkedPrefs(prefs);
        }

        static List<String> checkedActions(List<String> actions) {
            if (actions.stream().distinct().count() != actions.size() || !ACTIONS.containsAll(actions)) throw new IllegalArgumentException("actions: " + actions);
            return List.copyOf(actions);
        }

        /** 习惯值按默认值的类型：数值收数或 uniform / empirical，类别收标签或 categorical（默认是 categorical 时只收其标签），布尔不可覆盖 */
        static Map<String, JsonElement> checkedHabits(Map<String, JsonElement> habits) {
            Map<String, JsonElement> h = new TreeMap<>();
            for (var e : (habits == null ? Map.<String, JsonElement>of() : habits).entrySet()) {
                JsonElement def = DEFAULT_HABITS.get().get(e.getKey());
                if (def == null && openerShare(e.getKey())) def = new JsonPrimitive(0.0);
                if (def == null && retiredHabit(e.getKey())) {
                    ModLog.dataRetired("habits." + e.getKey());
                    continue;
                }
                if (def == null) throw new IllegalArgumentException("unknown habit: " + e.getKey());
                checkHabit(e.getKey(), def, e.getValue());
                h.put(e.getKey(), e.getValue().deepCopy());
            }
            return Collections.unmodifiableMap(h);
        }

        /** mace.opener.&lt;做法&gt; 是 MaceDraw 抽出的开场份额（结果键，不在 defaults.json），做法须是 prefs.maceOpener 的候选 */
        private static boolean openerShare(String key) {
            return key.startsWith(OPENER) && ContentRegistry.get().prefCandidates.getOrDefault("maceOpener", Set.of()).contains(key.substring(OPENER.length()));
        }

        /** 删掉的习惯键（UESC1216 珍珠落点 / 弧线、下落顺序、choiceJitter 清单；EM1228 选招的温度、剔除线和按档截断）：旧打法里出现只丢这一项，别的未知键照旧报错 */
        private static final Set<String> RETIRED_HABITS = Set.of("pearl.escapeTarget.away", "pearl.escapeTarget.cover", "pearl.escapeTarget.ally",
                "pearl.engageTarget", "pearl.arc", "descend.order", "choiceJitter.prefs.1", "choiceJitter.prefs.2", "choiceJitter.prefs.3",
                "choiceJitter.prefs.4", "choiceJitter.prefs.5", "choiceJitter.items.3", "elytraStun.use", "stunSlam.use",
                "crit.chase.edgeHits", "crit.chase.temper.0", "crit.chase.temper.1", "crit.chase.temper.2", "crit.chase.temper.3",
                "select.cutFrac", "select.commitment", "select.k");
        /** UESC1216 删掉的偏好组 */
        private static final Set<String> RETIRED_PREF_GROUPS = Set.of("escape", "heal", "approach", "chase", "idle");

        static boolean retiredHabit(String key) {
            return RETIRED_HABITS.contains(key);
        }

        private static void checkHabit(String key, JsonElement def, JsonElement v) {
            JsonElement shape = def instanceof JsonObject o && o.has("value") ? o.get("value") : def instanceof JsonObject o && o.has(DistJson.PER_UNIT) ? o.get(DistJson.PER_UNIT) : def;
            if (shape instanceof JsonPrimitive p && p.isBoolean()) throw new IllegalArgumentException("habit " + key + ": a switch, not overridable");
            boolean category = shape instanceof JsonPrimitive p && p.isString() || DistJson.isCategorical(shape);
            Set<String> vocabulary = DistJson.isCategorical(shape) ? Set.copyOf(DistJson.labels(shape.getAsJsonObject())) : null;
            String problem;
            if (v instanceof JsonPrimitive p && !p.isBoolean())
                problem = p.isNumber() != !category ? "expected " + (category ? "a label" : "a number")
                        : category && (p.getAsString().isBlank() || vocabulary != null && !vocabulary.contains(p.getAsString())) ? "unknown label " + p.getAsString()
                        : !category && !Double.isFinite(p.getAsDouble()) ? "not finite" : null;
            else if (v instanceof JsonObject dist) problem = publicDist(dist, category, vocabulary);
            else problem = "a value or a distribution";
            if (problem != null) throw new IllegalArgumentException("habit " + key + ": " + problem);
        }

        /** 协议 §3.1 公开分布子集：uniform{lo,hi,int?}、empirical{values}、categorical{p}；字段齐全且不多 */
        static String publicDist(JsonObject dist, boolean category, Set<String> vocabulary) {
            String kind = dist.get("dist") instanceof JsonPrimitive d && d.isString() ? d.getAsString() : "";
            Set<String> fields = switch (kind) {
                case "uniform" -> dist.has("int") ? Set.of("dist", "lo", "hi", "int") : Set.of("dist", "lo", "hi");
                case "empirical" -> Set.of("dist", "values");
                case "categorical" -> Set.of("dist", "p");
                default -> null;
            };
            if (fields == null || !dist.keySet().equals(fields)) return "only uniform, empirical or categorical with their own fields";
            if (category != kind.equals("categorical")) return category ? "expected a categorical" : "expected uniform or empirical";
            try {
                DistJson.parse(dist);
            } catch (RuntimeException bad) {
                return bad.getMessage();
            }
            if (kind.equals("uniform")) {
                double lo = dist.get("lo").getAsDouble(), hi = dist.get("hi").getAsDouble();
                if (!Double.isFinite(lo) || !Double.isFinite(hi) || !Double.isFinite(hi - lo)) return "lo and hi must be finite with a finite span";
                if (lo > hi) return "hi < lo";
                if (dist.has("int") && dist.get("int").getAsBoolean()) {
                    if (lo != Math.rint(lo) || hi != Math.rint(hi)) return "int: lo and hi must be integers";
                    if (hi - lo > Integer.MAX_VALUE - 1) return "int: at most " + Integer.MAX_VALUE + " candidates";
                }
                return null;
            }
            JsonObject table = dist.get(kind.equals("empirical") ? "values" : "p") instanceof JsonObject o ? o : null;
            if (table == null || table.isEmpty()) return "weights must be a non-empty object";
            double sum = 0;
            Set<Double> numbers = new java.util.HashSet<>();
            for (var e : table.entrySet()) {
                if (!(e.getValue() instanceof JsonPrimitive w) || !w.isNumber() || !(w.getAsDouble() >= 0) || !Double.isFinite(w.getAsDouble()))
                    return "weight " + e.getKey() + " must be a finite number >= 0";
                sum += w.getAsDouble();
                if (kind.equals("empirical")) {
                    double x;
                    try {
                        x = Double.parseDouble(e.getKey());
                    } catch (NumberFormatException bad) {
                        return "value " + e.getKey() + " is not a decimal number";
                    }
                    if (!Double.isFinite(x) || !numbers.add(x)) return "value " + e.getKey() + " is not finite or repeats another value";
                }
            }
            if (!(sum > 0) || !Double.isFinite(sum)) return "weights need a positive finite total";
            if (kind.equals("categorical") && vocabulary != null && !vocabulary.containsAll(DistJson.labels(dist))) return "unknown label";
            return null;
        }

        /** 偏好键见 ResolvedProfile.PrefKey；组和做法须在注册表的候选表里，倍率有限且 ≥ 0。只在一种情境里生效的旧键（组.when[条件].做法、组.byWeapon.武器.做法）没有表可作用，丢掉 */
        static Map<String, Double> checkedPrefs(Map<String, Double> prefs) {
            Map<String, Double> p = new TreeMap<>();
            var candidates = ContentRegistry.get().prefCandidates;
            for (var e : (prefs == null ? Map.<String, Double>of() : prefs).entrySet()) {
                boolean located = e.getKey().contains(".when[") || e.getKey().contains(".byWeapon.");
                var key = located ? null : ResolvedProfile.PrefKey.parse(e.getKey());
                if (located || RETIRED_PREF_GROUPS.contains(key.group())) {
                    ModLog.dataRetired("prefs." + e.getKey());
                    continue;
                }
                var group = candidates.containsKey(key.group()) ? candidates.get(key.group()) : candidates.getOrDefault(key.group().toLowerCase(java.util.Locale.ROOT), Set.of());
                if (!group.contains(key.candidate()))
                    throw new IllegalArgumentException("pref " + e.getKey() + ": " + key.group() + " has no candidate " + key.candidate());
                if (e.getValue() == null || !(e.getValue() >= 0) || e.getValue().isInfinite()) throw new IllegalArgumentException("pref " + e.getKey() + " must be a finite number >= 0");
                p.merge(key.toString(), e.getValue(), (a, b) -> a * b);
            }
            return Collections.unmodifiableMap(p);
        }

        @Override public Map<String, JsonElement> habits() {
            Map<String, JsonElement> out = new TreeMap<>();
            habits.forEach((k, v) -> out.put(k, v.deepCopy()));
            return out;
        }
    }

    /**
     * 解析结果：root = 链底的内置打法 ref（它自带的层见 PresetCatalog.profile，同 UnitSpec.profile），habits = 盖在抽好的习惯上的项（同 UnitSpec.habits），
     * prefs = 「组.做法」→ 倍率（overlay 叠成最上面一层 prefs.mul）
     */
    public record Resolved(String root, Map<String, Object> habits, Map<String, Double> prefs, List<String> actions) {
        public Resolved {
            actions = List.copyOf(actions);
            habits = Collections.unmodifiableMap(new LinkedHashMap<>(habits));
            prefs = Collections.unmodifiableMap(new TreeMap<>(prefs));
        }

        /** 目录缓存分布，每次解析预设时才按这名 Bot 的随机流抽。 */
        Resolved draw(Rng rng) {
            if (habits.values().stream().noneMatch(JsonElement.class::isInstance)) return this;
            var rolled = new LinkedHashMap<>(habits);
            rolled.replaceAll((k, v) -> v instanceof JsonElement dist ? value(dist, rng) : v);
            return new Resolved(root, rolled, prefs, actions);
        }

    }

    /** 这一个习惯值能否写进自建打法；null = 能，否则是原因 */
    public static String habitProblem(String key, JsonElement value) {
        try {
            Style.checkedHabits(Map.of(key, value));
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    /** 链检查不过的原因：code 为 REF / CYCLE / DEPTH / KEY / RANGE，missing = REF 时找不到的引用 */
    public record Problem(String code, String message, String missing) {}

    /**
     * 存自建打法与加载数据包打法共用的整链检查（C4）：self 以 ref 身份接到 lookup 上，沿 base 走到预设根，
     * 再查各层同键偏好的乘积有限；没问题为 null
     */
    static Problem chainProblem(String ref, Style self, Function<String, Style> lookup) {
        Walk w = walk(ref, at -> at.equals(ref) ? self : lookup.apply(at));
        if (w.problem() != null) return w.problem();
        Map<String, Double> product = new TreeMap<>();
        for (Layer l : w.layers()) (l.custom() != null ? l.custom().prefs() : l.preset().prefs()).forEach((k, x) -> product.merge(k, x, (a, b) -> a * b));
        for (var e : product.entrySet())
            if (!Double.isFinite(e.getValue())) return new Problem("RANGE", "prefs." + e.getKey() + ": product along the base chain is not finite", null);
        return null;
    }

    /** 链上一层：自建或数据包打法为 custom，预设根为 preset（未抽样，分布原样） */
    public record Layer(String ref, Style custom, Resolved preset) {}

    /** 走链结果：problem = null 时 layers 为从 ref 到预设根的各层 */
    record Walk(List<Layer> layers, Problem problem) {}

    /** 唯一的 base 链走法：至多 MAX_DEPTH 层派生、无环、终于预设根 */
    static Walk walk(String ref, Function<String, Style> lookup) {
        List<Layer> out = new java.util.ArrayList<>();
        List<String> trail = new java.util.ArrayList<>();
        for (String at = ref; ; ) {
            trail.add(at);
            Resolved preset = PresetCatalog.styles().get(at);
            if (preset != null) {
                out.add(new Layer(at, null, preset));
                return new Walk(out, null);
            }
            if (trail.indexOf(at) != trail.size() - 1) return new Walk(null, new Problem("CYCLE", "打法引用成环 " + String.join(" → ", trail), null));
            if (out.size() >= MAX_DEPTH) return new Walk(null, new Problem("DEPTH", "派生超过 " + MAX_DEPTH + " 层", null));
            Style own = PresetCatalog.id(at) == null ? lookup.apply(at) : null;
            if (own == null) return new Walk(null, new Problem("REF", "找不到 style " + at, at));
            out.add(new Layer(at, own, null));
            at = own.base();
        }
    }

    /** 从 ref 沿 base 到预设根的各层，不抽样（预览用同一条链）；lookup 按完整引用给 custom: 与数据包打法；认不出、断链、成环或超过 16 层派生为 null */
    public static List<Layer> chain(String ref, Function<String, Style> lookup) {
        return walk(ref, lookup).layers();
    }

    /** 先抽根，再从靠根的一层往上逐层覆盖；lookup 同 chain；认不出或 base 链断了为 null */
    public static Resolved resolve(String ref, Rng rng, Function<String, Style> lookup) {
        var layers = chain(ref, lookup);
        if (layers == null) return null;
        Resolved r = layers.getLast().preset().draw(rng);
        for (int i = layers.size() - 2; i >= 0; i--) r = custom(r, layers.get(i).custom(), rng);
        return r;
    }

    private static Resolved custom(Resolved base, Style s, Rng rng) {
        Map<String, Object> habits = new LinkedHashMap<>(base.habits());
        s.habits().forEach((k, v) -> habits.put(k, value(v, rng)));
        Map<String, Double> prefs = new TreeMap<>(base.prefs());
        s.prefs().forEach((k, x) -> prefs.merge(k, x, (a, b) -> a * b));
        return new Resolved(base.root(), habits, prefs, s.actions().isEmpty() ? base.actions() : s.actions());
    }

    /** 固定值原样（数 → Double，其余按类别名）；DistJson 抽一次，类别型给类别名 */
    static Object value(JsonElement v, Rng rng) {
        if (v.isJsonPrimitive()) return v.getAsJsonPrimitive().isNumber() ? (Object) v.getAsDouble() : v.getAsString();
        double x = DistJson.parse(v).sample(rng);
        return DistJson.isCategorical(v) ? DistJson.labels(v.getAsJsonObject()).get((int) x) : (Object) x;
    }

}
