package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §10 函数页的模型：一个 DistJson 值拆成形状 + 参数，按发起字段收窄（{@link Field}）。
 * 每个形状各记一份参数（切形状不丢）；新形状以进入时的固定值为起点，缺的参数为「未设置」，{@link #problem} 不放行。
 * 固定值写裸数（类别字段写类别名）；等级权重写 {"dist":"empirical","values":{"1":…}}；其余写 {"dist":id,…}，可取整的形状带 int。
 */
final class DistForm {
    /** 参数的种类：VALUE 落在字段范围、POSITIVE 须 > 0、PROB 0–1、WEIGHT ≥ 0（份额）、LABEL 类别名 */
    enum Kind { VALUE, POSITIVE, PROB, WEIGHT, LABEL }

    /** 0–7 各占一格，其余在 8 轮换；keys 带 ? 为可选；map 为可变长表的键 */
    enum Shape {
        FIXED("fixed", Items.PAPER, false, null, "v"),
        UNIFORM("uniform", Items.STICK, true, null, "lo", "hi"),
        NORMAL("normal", Items.CLOCK, true, null, "mu", "sd", "lo?", "hi?"),
        BETA("beta", Items.WHEAT_SEEDS, false, null, "a", "b"),
        BERNOULLI("bernoulli", Items.REDSTONE, false, null, "p"),
        EMPIRICAL("empirical", Items.BOOK, false, "values"),
        TIER("tier", Items.EXPERIENCE_BOTTLE, false, "values"),
        CATEGORICAL("categorical", Items.CHEST, false, "p"),
        EXGAUSS("exgauss", Items.COMPARATOR, true, null, "mu", "sigma", "tau", "lo?", "hi?"),
        LOGNORMAL("lognormal", Items.COMPARATOR, false, null, "median", "sigma", "lo?", "hi?"),
        ZERO_BETA("zeroInflatedBeta", Items.COMPARATOR, false, null, "p0", "a", "b"),
        ZERO_LOGNORMAL("zeroInflatedLognormal", Items.COMPARATOR, false, null, "p0", "median", "sigma", "lo?", "hi?"),
        BUCKETS("bucketPmf", Items.COMPARATOR, false, "buckets"),
        QUANTILES("quantiles", Items.COMPARATOR, true, null, "lo", "hi");

        static final int OTHER = 8;
        final String id;
        final Item icon;
        final boolean integer;
        final String map;
        final List<String> keys;

        Shape(String id, Item icon, boolean integer, String map, String... keys) {
            this.id = id;
            this.icon = icon;
            this.integer = integer;
            this.map = map;
            this.keys = List.of(keys);
        }

        int slot() {
            return Math.min(ordinal(), OTHER);
        }

        /** 47 可添加参数 */
        boolean grows() {
            return this == EMPIRICAL || this == BUCKETS || this == QUANTILES;
        }
    }

    /**
     * 发起字段的约束：开哪些形状、取值范围、只取整数、等级数（N 档权重，0 = 不开）、类别名（null = 数值字段）、帮助里加的一行（可为 null）
     */
    record Field(List<Shape> shapes, double min, double max, boolean integer, int levels, List<String> labels, Component note) {
        /** 偏好：只开固定，写数值 */
        static Field preference() {
            return new Field(List.of(Shape.FIXED), 0, Double.POSITIVE_INFINITY, false, 0, null, null);
        }

        /** 熟练度基础档：只开等级 1–5 的权重（固定等级在上级选） */
        static Field proficiency() {
            return new Field(List.of(Shape.TIER), 1, 5, true, 5, null, PanelLore.tr("level.scale"));
        }

        /** 类别习惯：只开合法类别的固定值与 categorical */
        static Field habit(List<String> labels) {
            return new Field(List.of(Shape.FIXED, Shape.CATEGORICAL), 0, Double.POSITIVE_INFINITY, false, 0, List.copyOf(labels), null);
        }

        /** 概率事件 */
        static Field probability() {
            return new Field(List.of(Shape.BERNOULLI), 0, 1, false, 0, null, null);
        }

        /** 耐久比例：限于 0–1 的分布 */
        static Field ratio() {
            return new Field(List.of(Shape.FIXED, Shape.UNIFORM, Shape.BETA, Shape.EMPIRICAL, Shape.ZERO_BETA, Shape.QUANTILES), 0, 1, false, 0, null, null);
        }

        /** 通用数值；integer 时只开能出整数的形状并强制取整 */
        static Field number(double min, double max, boolean integer) {
            List<Shape> shapes = integer
                    ? List.of(Shape.FIXED, Shape.UNIFORM, Shape.NORMAL, Shape.EMPIRICAL, Shape.EXGAUSS, Shape.BUCKETS, Shape.QUANTILES)
                    : Arrays.stream(Shape.values()).filter(s -> s != Shape.TIER && s != Shape.CATEGORICAL).toList();
            return new Field(shapes, min, max, integer, 0, null, null);
        }

        boolean allows(Shape s) {
            return shapes.contains(s);
        }
    }

    /** 参数格：key 为 JSON 键（mapEntry 时为表里的键），removable = 51 可删 */
    record Param(String key, Kind kind, boolean mapEntry, boolean removable) {}

    final Field field;
    private final Map<Shape, JsonObject> memo = new EnumMap<>(Shape.class);
    private Shape shape;
    private double center;
    private String selected;

    DistForm(Field field, JsonElement origin) {
        this.field = field;
        reset(origin);
    }

    /** 读进入时的值；形状不在本字段允许内则换成第一个允许的形状（以原固定值为起点） */
    void reset(JsonElement origin) {
        memo.clear();
        selected = null;
        Double fixed = origin instanceof JsonPrimitive p && p.isNumber() ? Double.valueOf(p.getAsDouble())
                : DistJson.isDist(origin) && origin.getAsJsonObject().get("v") instanceof JsonPrimitive v && v.isNumber() ? v.getAsDouble() : null;
        center = fixed != null ? fixed : Math.clamp(0, field.min, field.max);
        Shape read = null;
        JsonObject body = new JsonObject();
        if (origin instanceof JsonPrimitive p && (p.isNumber() || p.isString())) {
            read = Shape.FIXED;
            body.add("v", p.deepCopy());
        } else if (DistJson.isDist(origin)) {
            JsonObject o = origin.getAsJsonObject();
            String id = o.get("dist").getAsString();
            for (Shape s : Shape.values()) if (s.id.equals(id)) read = s;
            if (read == Shape.EMPIRICAL && field.levels > 0 && o.get("values") instanceof JsonObject values
                    && values.keySet().stream().allMatch(this::levelKey)) read = Shape.TIER;
            for (var e : o.entrySet()) if (!e.getKey().equals("dist")) body.add(e.getKey(), e.getValue().deepCopy());
            // 等级权重缺的档即权重 0（默认金字塔只写 1、3、5 级），补齐才能直接确定
            if (read == Shape.TIER) for (int k = 1; k <= field.levels; k++)
                if (!body.getAsJsonObject("values").has(String.valueOf(k))) body.getAsJsonObject("values").add(String.valueOf(k), num(0));
        }
        if (read != null && field.allows(read)) {
            shape = read;
            memo.put(read, body);
        } else {
            shape = field.shapes.getFirst();
            memo.put(shape, seed(shape, origin instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null));
        }
    }

    private boolean levelKey(String k) {
        return k.matches("\\d+") && Integer.parseInt(k) >= 1 && Integer.parseInt(k) <= field.levels;
    }

    private JsonObject seed(Shape s, String label) {
        JsonObject o = new JsonObject();
        boolean whole = center == Math.rint(center);
        switch (s) {
            case FIXED -> o.add("v", field.labels != null ? new JsonPrimitive(label != null && field.labels.contains(label) ? label : field.labels.getFirst()) : num(center));
            case UNIFORM, QUANTILES -> o.add("lo", num(center));
            case NORMAL, EXGAUSS -> o.add("mu", num(center));
            case LOGNORMAL, ZERO_LOGNORMAL -> {
                if (center > 0) o.add("median", num(center));
            }
            case BERNOULLI -> {
                if (center >= 0 && center <= 1) o.add("p", num(center));
            }
            case EMPIRICAL -> o.add("values", single(StyleEditor.num(center)));
            case TIER -> {
                JsonObject values = new JsonObject();
                for (int k = 1; k <= field.levels; k++) values.add(String.valueOf(k), num(whole && center == k ? 1 : 0));
                o.add("values", values);
            }
            case CATEGORICAL -> {
                JsonObject p = new JsonObject();
                for (String l : field.labels) p.add(l, num(l.equals(label) ? 1 : 0));
                o.add("p", p);
            }
            case BUCKETS -> o.add("buckets", whole && center >= 0 ? single((long) center + "-" + (long) center) : new JsonObject());
            default -> { }
        }
        if (s.integer && field.integer) o.addProperty("int", true);
        return o;
    }

    private static JsonObject single(String key) {
        JsonObject o = new JsonObject();
        o.add(key, num(1));
        return o;
    }

    static JsonPrimitive num(double v) {
        double r = Math.round(v * 1e6) / 1e6;
        return r == Math.rint(r) && Math.abs(r) < 1e15 ? new JsonPrimitive((long) r) : new JsonPrimitive(r);
    }

    // ---------------- 形状 ----------------

    Shape shape() {
        return shape;
    }

    void shape(Shape s) {
        if (!field.allows(s) || s == shape) return;
        shape = s;
        selected = null;
        memo.computeIfAbsent(s, k -> seed(k, null));
    }

    /** 8 格：在允许的其他形状里轮换（dir = ±1） */
    void cycleOther(int dir) {
        List<Shape> others = others();
        if (others.isEmpty()) return;
        int at = others.indexOf(shape);
        shape(others.get(at < 0 ? (dir > 0 ? 0 : others.size() - 1) : Math.floorMod(at + dir, others.size())));
    }

    List<Shape> others() {
        return field.shapes.stream().filter(s -> s.slot() == Shape.OTHER).toList();
    }

    private JsonObject body() {
        return memo.get(shape);
    }

    // ---------------- 参数 ----------------

    List<Param> params() {
        JsonObject b = body();
        List<Param> out = new ArrayList<>();
        for (String k : shape.keys) {
            boolean optional = k.endsWith("?");
            String key = optional ? k.substring(0, k.length() - 1) : k;
            if (shape == Shape.QUANTILES && key.equals("hi")) {
                b.keySet().stream().filter(DistForm::quantileKey).sorted(Comparator.comparingInt(DistForm::percent))
                        .forEach(q -> out.add(new Param(q, Kind.VALUE, false, true)));
            }
            out.add(new Param(key, kindOf(key), false, optional));
        }
        if (shape.map != null) for (String k : mapKeys()) out.add(new Param(k, Kind.WEIGHT, true, removable(k)));
        return out;
    }

    private Kind kindOf(String key) {
        return switch (key) {
            case "v" -> field.labels != null ? Kind.LABEL : Kind.VALUE;
            case "lo", "hi", "mu" -> Kind.VALUE;
            case "p", "p0" -> Kind.PROB;
            default -> Kind.POSITIVE;
        };
    }

    private List<String> mapKeys() {
        JsonObject m = body().getAsJsonObject(shape.map);
        List<String> keys = new ArrayList<>();
        switch (shape) {
            case TIER -> {
                for (int k = 1; k <= field.levels; k++) keys.add(String.valueOf(k));
            }
            case CATEGORICAL -> keys.addAll(field.labels);
            default -> { }
        }
        List<String> rest = new ArrayList<>(m == null ? List.of() : m.keySet());
        rest.removeAll(keys);
        if (shape == Shape.EMPIRICAL) rest.sort(Comparator.comparingDouble(DistForm::number));
        if (shape == Shape.BUCKETS) rest.sort(Comparator.comparingDouble(k -> number(k.split("-")[0])));
        keys.addAll(rest);
        return keys;
    }

    private boolean removable(String key) {
        return switch (shape) {
            case TIER -> false;
            case CATEGORICAL -> !field.labels.contains(key);
            default -> true;
        };
    }

    private static boolean quantileKey(String k) {
        return k.matches("p\\d{1,2}") && percent(k) > 0;
    }

    private static int percent(String k) {
        return Integer.parseInt(k.substring(1));
    }

    private static double number(String s) {
        try {
            return Double.parseDouble(s.strip());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    JsonElement get(Param p) {
        if (!p.mapEntry()) return body().get(p.key());
        JsonObject m = body().getAsJsonObject(shape.map);
        return m == null ? null : m.get(p.key());
    }

    void set(Param p, JsonElement v) {
        selected = p.key();
        if (!p.mapEntry()) body().add(p.key(), v);
        else {
            if (body().getAsJsonObject(shape.map) == null) body().add(shape.map, new JsonObject());
            body().getAsJsonObject(shape.map).add(p.key(), v);
        }
    }

    void remove(Param p) {
        if (!p.removable()) return;
        if (p.mapEntry()) body().getAsJsonObject(shape.map).remove(p.key());
        else body().remove(p.key());
        selected = null;
    }

    Param selected() {
        for (Param p : params()) if (p.key().equals(selected)) return p;
        return null;
    }

    void select(Param p) {
        selected = p.key();
    }

    boolean integer() {
        return field.integer || shape.integer && body().has("int") && body().get("int").getAsBoolean();
    }

    /** 36：只给能取整的形状，整数字段固定开着 */
    void toggleInteger() {
        if (!shape.integer || field.integer) return;
        if (integer()) body().remove("int");
        else body().addProperty("int", true);
    }

    double step(Param p) {
        return switch (p.kind()) {
            case VALUE -> integer() ? 1 : 0.1;
            case PROB, WEIGHT -> 0.01;
            default -> 0.1;
        };
    }

    /** 数值格走 n 步（未设置先取起点）；类别名按表轮换 */
    void step(Param p, int n) {
        JsonElement now = get(p);
        if (p.kind() == Kind.LABEL) {
            int at = now instanceof JsonPrimitive s ? field.labels.indexOf(s.getAsString()) : -1;
            set(p, new JsonPrimitive(field.labels.get(at < 0 ? 0 : Math.floorMod(at + Integer.signum(n), field.labels.size()))));
            return;
        }
        if (!(now instanceof JsonPrimitive v && v.isNumber())) {
            set(p, num(start(p)));
            return;
        }
        double next = v.getAsDouble() + step(p) * n;
        next = switch (p.kind()) {
            case VALUE -> Math.clamp(next, field.min, field.max);
            case PROB -> Math.clamp(next, 0, 1);
            case WEIGHT -> Math.max(0, next);
            default -> next > 0 ? next : v.getAsDouble();
        };
        set(p, num(next));
    }

    private double start(Param p) {
        return switch (p.kind()) {
            case VALUE -> center;
            case PROB -> 0.5;
            default -> 1;
        };
    }

    /** 37 铁砧的单值：合法则返回规范写法，否则 null */
    String accepts(Param p, String text) {
        String t = text == null ? "" : text.strip();
        if (p.kind() == Kind.LABEL) return field.labels.contains(t) ? t : null;
        double d = number(t);
        return valueProblem(p.key(), p.kind(), d) == null ? StyleEditor.num(d) : null;
    }

    void exact(Param p, String text) {
        set(p, p.kind() == Kind.LABEL ? new JsonPrimitive(text) : num(Double.parseDouble(text)));
    }

    /** 47 的新键：合法且不重复则返回规范写法，否则 null */
    String newKey(String text) {
        String t = text == null ? "" : text.strip();
        String key = switch (shape) {
            case EMPIRICAL -> {
                double d = number(t);
                yield Double.isFinite(d) && d >= field.min && d <= field.max && (!field.integer || d == Math.rint(d)) ? StyleEditor.num(d) : null;
            }
            case BUCKETS -> {
                if (!t.matches("\\d{1,9}(\\s*-\\s*\\d{1,9})?")) yield null;
                String[] r = t.split("-");
                long lo = Long.parseLong(r[0].strip()), hi = Long.parseLong(r[r.length - 1].strip());
                yield lo <= hi && lo >= field.min && hi <= field.max ? lo + "-" + hi : null;
            }
            case QUANTILES -> {
                String n = t.startsWith("p") ? t.substring(1) : t;
                yield n.matches("\\d{1,2}") && Integer.parseInt(n) >= 1 ? "p" + Integer.parseInt(n) : null;
            }
            default -> null;
        };
        if (key == null) return null;
        return params().stream().anyMatch(p -> p.key().equals(key)) ? null : key;
    }

    void add(String key) {
        if (shape == Shape.QUANTILES) {
            JsonObject b = body();
            boolean both = b.get("lo") instanceof JsonPrimitive lo && lo.isNumber() && b.get("hi") instanceof JsonPrimitive hi && hi.isNumber();
            double v = both ? (b.get("lo").getAsDouble() + b.get("hi").getAsDouble()) / 2 : center;
            set(new Param(key, Kind.VALUE, false, true), num(integer() ? Math.rint(v) : v));
        } else set(new Param(key, Kind.WEIGHT, true, true), num(1));
    }

    // ---------------- 输出与校验 ----------------

    /** 当前形状的 DistJson（参数缺也照写，校验由 {@link #problem} 管） */
    JsonElement json() {
        JsonObject b = body();
        if (shape == Shape.FIXED) return b.has("v") ? b.get("v").deepCopy() : JsonNull.INSTANCE;
        JsonObject o = new JsonObject();
        o.addProperty("dist", shape == Shape.TIER ? "empirical" : shape.id);
        for (Param p : params()) if (!p.mapEntry() && b.has(p.key())) o.add(p.key(), b.get(p.key()).deepCopy());
        if (shape.map != null) {
            JsonObject m = new JsonObject();
            for (Param p : params()) if (p.mapEntry() && get(p) != null) m.add(p.key(), get(p).deepCopy());
            o.add(shape.map, m);
        }
        if (shape.integer && integer()) o.addProperty("int", true);
        return o;
    }

    Component name(Param p) {
        return shape == Shape.TIER && p.mapEntry() ? PanelLore.tr("fn.level", p.key()) : Component.literal(p.key());
    }

    /** 53 前的校验；null = 可回填 */
    Component problem() {
        if (!field.allows(shape)) return PanelLore.tr("fn.blocked");
        double sum = 0;
        for (Param p : params()) {
            JsonElement v = get(p);
            if (v == null || v.isJsonNull()) {
                if (p.removable() && !p.mapEntry()) continue; // 形状里带 ? 的可选参数（lo? / hi?）不填就是不截断
                return PanelLore.tr("fn.missing", name(p));
            }
            if (p.kind() == Kind.LABEL) {
                if (!(v instanceof JsonPrimitive l && field.labels.contains(l.getAsString()))) return PanelLore.tr("fn.label", StyleEditor.show(v));
                continue;
            }
            if (!(v instanceof JsonPrimitive n && n.isNumber())) return PanelLore.tr("edit.invalid", name(p));
            Component no = valueProblem(p.key(), p.kind(), n.getAsDouble());
            if (no != null) return no;
            if (p.mapEntry()) {
                sum += n.getAsDouble();
                no = keyProblem(p.key());
                if (no != null) return no;
            }
        }
        if (shape.map != null && !(sum > 0)) return PanelLore.tr("choice.zero");
        JsonObject b = body();
        if (b.get("lo") instanceof JsonPrimitive lo && b.get("hi") instanceof JsonPrimitive hi && lo.getAsDouble() > hi.getAsDouble())
            return PanelLore.tr("fn.interval");
        if (shape == Shape.QUANTILES) {
            double last = Double.NEGATIVE_INFINITY;
            for (Param p : params()) {
                double q = get(p).getAsDouble();
                if (q < last) return PanelLore.tr("fn.order");
                last = q;
            }
        }
        if (shape == Shape.FIXED) return null;
        try {
            DistJson.parse(json());
        } catch (RuntimeException e) {
            return PanelLore.tr("fn.parse", String.valueOf(e.getMessage()));
        }
        return null;
    }

    private Component valueProblem(String key, Kind kind, double d) {
        Component name = Component.literal(key);
        if (!Double.isFinite(d)) return PanelLore.tr("edit.invalid", name);
        return switch (kind) {
            case VALUE -> d < field.min || d > field.max ? PanelLore.tr("fn.bounds", name, StyleEditor.num(field.min), StyleEditor.num(field.max))
                    : field.integer && d != Math.rint(d) ? PanelLore.tr("fn.whole", name) : null;
            case POSITIVE -> d > 0 ? null : PanelLore.tr("fn.positive", name);
            case PROB -> d >= 0 && d <= 1 ? null : PanelLore.tr("fn.probability", name);
            case WEIGHT -> d >= 0 ? null : PanelLore.tr("edit.invalid", name);
            case LABEL -> null;
        };
    }

    /** 可变长表的键：经验分布的取值、区间的上下界都要落在字段范围内 */
    private Component keyProblem(String key) {
        return switch (shape) {
            case EMPIRICAL -> valueProblem(key, Kind.VALUE, number(key));
            case BUCKETS -> {
                if (!key.matches("\\d+-\\d+")) yield PanelLore.tr("edit.invalid", Component.literal(key));
                Component lo = valueProblem(key, Kind.VALUE, number(key.split("-")[0]));
                yield lo != null ? lo : valueProblem(key, Kind.VALUE, number(key.split("-")[1]));
            }
            case CATEGORICAL -> field.labels.contains(key) ? null : PanelLore.tr("fn.label", key);
            default -> null;
        };
    }

    /** 38：结果或错误；表类给各项占比，连续分布用固定种子抽 1000 次给均值与 P10 / P50 / P90 */
    List<Component> preview() {
        Component no = problem();
        if (no != null) return List.of(no);
        if (shape == Shape.FIXED) return List.of(PanelLore.tr("fn.result", StyleEditor.show(json())));
        List<Component> out = new ArrayList<>();
        if (shape.map != null) {
            double sum = 0;
            for (Param p : params()) if (p.mapEntry()) sum += get(p).getAsDouble();
            for (Param p : params()) if (p.mapEntry()) out.add(PanelLore.tr("fn.share", name(p), StyleEditor.num(get(p).getAsDouble() * 100 / sum)));
            return out;
        }
        Dist d = DistJson.parse(json());
        Rng rng = rng(new SplittableRandom(1));
        double[] xs = new double[1000];
        double mean = 0;
        for (int i = 0; i < xs.length; i++) mean += (xs[i] = d.sample(rng)) / xs.length;
        Arrays.sort(xs);
        out.add(PanelLore.tr("fn.mean", StyleEditor.num(mean)));
        out.add(PanelLore.tr("fn.spread", StyleEditor.num(xs[100]), StyleEditor.num(xs[500]), StyleEditor.num(xs[900])));
        return out;
    }

    /** 预览抽样不走 Rng.of：不计入全局抽取次数 */
    private static Rng rng(SplittableRandom g) {
        return new Rng() {
            public double nextDouble() {return g.nextDouble();}
            public float nextFloat() {return g.nextFloat();}
            public int nextInt(int bound) {return g.nextInt(bound);}
            public long nextLong() {return g.nextLong();}
            public boolean nextBoolean() {return g.nextBoolean();}
            public double nextGaussian() {return g.nextGaussian();}
        };
    }
}
