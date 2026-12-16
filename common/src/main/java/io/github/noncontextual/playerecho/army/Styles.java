package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonElement;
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
import java.util.function.IntFunction;

/** 打法（design/player_layer_1213.md §2c、§4a）：习惯（habits）与偏好（prefs）成套 */
public final class Styles {
    private Styles() {}

    /** 自建打法串着 base 最多几层（防环） */
    static final int MAX_DEPTH = 16;
    private static final PerRegistry<Map<String, JsonElement>> DEFAULT_HABITS = new PerRegistry<>(ContentRegistry::defaultHabits);
    /** 已登记的专属动作（boss/UnderscoreCannon 读） */
    public static final Set<String> ACTIONS = Set.of("underscoreCannon");

    /**
     * 自建：base = 打法引用（preset: / custom:，自建必须从一份打法复制），habits = 有默认值的习惯覆盖项：固定值（数或类别名）或 DistJson，
     * prefs = 「组.做法」→ 倍率（≥ 0）
     */
    public record Style(String name, String icon, String base, Map<String, JsonElement> habits, Map<String, Double> prefs, List<String> actions) {
        public Style {
            actions = checkedActions(actions);
            EntryStore.checkName(name);
            EntryStore.checkIcon(icon);
            if (base == null || !base.startsWith(PresetCatalog.PRESET) && PresetCatalog.customNo(base) == 0)
                throw new IllegalArgumentException("base must be a style ref: " + base);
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
                if (def == null) throw new IllegalArgumentException("unknown habit: " + e.getKey());
                checkHabit(e.getKey(), def, e.getValue());
                h.put(e.getKey(), e.getValue().deepCopy());
            }
            return Collections.unmodifiableMap(h);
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
            if (kind.equals("uniform") && dist.get("lo").getAsDouble() > dist.get("hi").getAsDouble()) return "hi < lo";
            if (kind.equals("categorical") && vocabulary != null && !vocabulary.containsAll(DistJson.labels(dist))) return "unknown label";
            return null;
        }

        /** 偏好键见 ResolvedProfile.PrefKey；组和做法须在注册表的候选表里，倍率有限且 ≥ 0 */
        static Map<String, Double> checkedPrefs(Map<String, Double> prefs) {
            Map<String, Double> p = new TreeMap<>();
            var candidates = ContentRegistry.get().prefCandidates;
            for (var e : (prefs == null ? Map.<String, Double>of() : prefs).entrySet()) {
                var key = ResolvedProfile.PrefKey.parse(e.getKey());
                var group = candidates.containsKey(key.group()) ? candidates.get(key.group()) : candidates.getOrDefault(key.group().toLowerCase(java.util.Locale.ROOT), Set.of());
                if (!group.contains(key.candidate()))
                    throw new IllegalArgumentException("pref " + e.getKey() + ": " + key.group() + " has no candidate " + key.candidate());
                if (e.getValue() == null || !(e.getValue() >= 0) || e.getValue().isInfinite()) throw new IllegalArgumentException("pref " + e.getKey() + " must be a finite number >= 0");
                p.put(e.getKey(), e.getValue());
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
     * 解析结果：profile = 档案（同 UnitSpec.profile），habits = 盖在抽好的习惯上的项（同 UnitSpec.habits），
     * prefs = 「组.做法」→ 倍率（overlay 叠成最上面一层 prefs.mul）
     */
    public record Resolved(String profile, Map<String, Object> habits, Map<String, Double> prefs, List<String> actions) {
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
            return new Resolved(profile, rolled, prefs, actions);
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

    /** 单表偏好要沿 base 链在根档案里找到那张表；没问题为 null */
    static String locatedPrefsProblem(Style s, IntFunction<Style> lookup) {
        var layers = chain(s.base(), lookup);
        if (layers == null) return null;
        ResolvedProfile rp = Roster.resolved(layers.getLast().preset().profile());
        for (String key : s.prefs().keySet()) {
            var k = ResolvedProfile.PrefKey.parse(key);
            if (k.table() != null && !rp.hasPrefTable(k.group(), k.table())) return "prefs." + key + ": no such table";
        }
        return null;
    }

    /** 链上一层：自建为 custom，预设根为 preset（未抽样，分布原样） */
    public record Layer(String ref, Style custom, Resolved preset) {}

    /** 从 ref 沿 base 到预设根的各层，不抽样（预览用同一条链）；认不出、断链或超过 16 层自建为 null */
    public static List<Layer> chain(String ref, IntFunction<Style> lookup) {
        List<Layer> out = new java.util.ArrayList<>();
        for (String at = ref; ; ) {
            Resolved preset = PresetCatalog.styles().get(at);
            if (preset != null) {
                out.add(new Layer(at, null, preset));
                return out;
            }
            Style own = out.size() < MAX_DEPTH ? lookup.apply(PresetCatalog.customNo(at)) : null;
            if (own == null) return null;
            out.add(new Layer(at, own, null));
            at = own.base();
        }
    }

    /** ref = preset: / custom:（custom 由 lookup 按编号给）；先抽根，再从靠根的一层往上逐层覆盖；认不出或 base 链断了为 null */
    public static Resolved resolve(String ref, Rng rng, IntFunction<Style> lookup) {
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
        return new Resolved(io.github.noncontextual.playerecho.unit.UnitSpec.Profile.parse(base.profile()).address(), habits, prefs, s.actions().isEmpty() ? base.actions() : s.actions());
    }

    /** 固定值原样（数 → Double，其余按类别名）；DistJson 抽一次，类别型给类别名 */
    static Object value(JsonElement v, Rng rng) {
        if (v.isJsonPrimitive()) return v.getAsJsonPrimitive().isNumber() ? (Object) v.getAsDouble() : v.getAsString();
        double x = DistJson.parse(v).sample(rng);
        return DistJson.isCategorical(v) ? DistJson.labels(v.getAsJsonObject()).get((int) x) : (Object) x;
    }

}
