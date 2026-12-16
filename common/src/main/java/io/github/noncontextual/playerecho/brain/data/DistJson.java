package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.Dist;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** §10.2 分布写法 → Dist */
public final class DistJson {
    /**
     * 档位表里的写法中还没有采样实现的；0.8.3 第 6b 步 quantiles 实现、empiricalScaled 在装表时换成 quantiles（ContentRegistry），清空。
     * 加载校验不再放行未实现写法（AC-PARAM-1⑥，10-31 审计 #3）
     */
    static final Set<String> DEFERRED = Set.of();

    /** 每兵抽一次的叶子 / 参数（§8.6），由 assign.HabitDraw 换成数 */
    public static final String PER_UNIT = "perUnit";

    private DistJson() {}

    public static boolean isDist(JsonElement e) {
        return e != null && e.isJsonObject() && e.getAsJsonObject().has("dist");
    }

    /** 写法不认识或缺字段时抛 IllegalArgumentException；DEFERRED 写法同样抛 */
    public static Dist parse(JsonElement e) {
        if (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) return new Dist.Fixed(e.getAsDouble());
        if (!isDist(e)) throw new IllegalArgumentException("not a distribution: " + e);
        JsonObject o = e.getAsJsonObject();
        String kind = o.get("dist").getAsString();
        boolean integer = o.has("int") && o.get("int").getAsBoolean();
        Dist d = switch (kind) {
            case "fixed" -> new Dist.Fixed(req(o, "v"));
            case "uniform" -> new Dist.Uniform(req(o, "lo"), req(o, "hi"), integer);
            case "normal" -> new Dist.Normal(req(o, "mu"), req(o, "sd"), integer);
            case "exgauss" -> new Dist.ExGaussian(req(o, "mu"), req(o, "sigma"), req(o, "tau"),
                    o.has("lo") ? o.get("lo").getAsDouble() : Double.NEGATIVE_INFINITY,
                    o.has("hi") ? o.get("hi").getAsDouble() : Double.POSITIVE_INFINITY, integer);
            case "beta" -> new Dist.Beta(req(o, "a"), req(o, "b"));
            case "zeroInflatedBeta" -> new Dist.ZeroInflatedBeta(req(o, "p0"), req(o, "a"), req(o, "b"));
            case "lognormal" -> {
                if (!o.has("sigma")) throw new IllegalArgumentException("lognormal without sigma not implemented yet");
                yield new Dist.LogNormal(req(o, "median"), req(o, "sigma"));
            }
            case "bucketPmf" -> {
                if (!o.has("buckets") || !o.get("buckets").isJsonObject()) throw new IllegalArgumentException("bucketPmf: buckets");
                var entries = o.getAsJsonObject("buckets").entrySet();
                int[] lo = new int[entries.size()], hi = new int[entries.size()];
                double[] w = new double[entries.size()];
                int i = 0;
                for (Map.Entry<String, JsonElement> en : entries) {
                    String[] r = en.getKey().split("-");
                    lo[i] = Integer.parseInt(r[0].trim());
                    hi[i] = Integer.parseInt(r[r.length - 1].trim());
                    if (hi[i] < lo[i]) throw new IllegalArgumentException("bucketPmf: bucket " + en.getKey());
                    w[i++] = en.getValue().getAsDouble();
                }
                yield new Dist.BucketPmf(lo, hi, w);
            }
            case "empirical" -> {
                if (!o.has("values") || !o.get("values").isJsonObject()) throw new IllegalArgumentException("empirical: values");
                var entries = o.getAsJsonObject("values").entrySet();
                double[] values = new double[entries.size()], counts = new double[entries.size()];
                int i = 0;
                for (Map.Entry<String, JsonElement> en : entries) {
                    values[i] = Double.parseDouble(en.getKey());
                    counts[i++] = en.getValue().getAsDouble();
                }
                yield new Dist.Empirical(values, counts);
            }
            case "zeroInflatedLognormal" -> {
                Dist ln = new Dist.LogNormal(req(o, "median"), req(o, "sigma"));
                if (o.has("lo") || o.has("hi")) ln = new Dist.Clamped(ln, o.has("lo") ? o.get("lo").getAsDouble() : Double.NEGATIVE_INFINITY,
                        o.has("hi") ? o.get("hi").getAsDouble() : Double.POSITIVE_INFINITY);
                yield new Dist.ZeroInflated(req(o, "p0"), ln);
            }
            case "bernoulli" -> new Dist.Bernoulli(req(o, "p"));
            case "quantiles" -> quantiles(o, integer);
            case "empiricalScaled" -> throw new IllegalArgumentException("empiricalScaled must be resolved against its 'from' tier when the table loads");
            case "categorical" -> {
                List<String> labels = labels(o);
                double[] idx = new double[labels.size()], w = new double[labels.size()];
                for (int i = 0; i < idx.length; i++) {
                    idx[i] = i;
                    w[i] = o.getAsJsonObject("p").get(labels.get(i)).getAsDouble();
                    if (!(w[i] >= 0)) throw new IllegalArgumentException("categorical: weight " + labels.get(i));
                }
                yield new Dist.Empirical(idx, w);
            }
            default -> throw new IllegalArgumentException(DEFERRED.contains(kind) ? "dist '" + kind + "' not implemented yet" : "unknown dist '" + kind + "'");
        };
        if ((kind.equals("normal") || kind.equals("lognormal")) && (o.has("lo") || o.has("hi"))) {
            d = new Dist.Clamped(d, o.has("lo") ? o.get("lo").getAsDouble() : Double.NEGATIVE_INFINITY,
                    o.has("hi") ? o.get("hi").getAsDouble() : Double.POSITIVE_INFINITY);
        }
        return d;
    }

    /**
     * 类别型（只用在 perUnit 里，§8.6）：{"dist":"categorical","p":{"back":0.5,…}}；抽出的是类别下标，HabitDraw 写回类别名
     */
    public static boolean isCategorical(JsonElement e) {
        return isDist(e) && e.getAsJsonObject().get("dist").getAsString().equals("categorical");
    }

    /** 类别型的类别名，按 JSON 顺序（下标即 parse 抽出的值） */
    public static List<String> labels(JsonObject o) {
        if (!o.has("p") || !o.get("p").isJsonObject() || o.getAsJsonObject("p").size() == 0) throw new IllegalArgumentException("categorical: p");
        return new ArrayList<>(o.getAsJsonObject("p").keySet());
    }

    /**
     * quantiles：lo（p0）、若干 pNN、hi（p100），按 p 升序；缺 lo / hi 加载失败（tier_table_mapping 协调者裁决 #3：p0 与 p100 显式写出）
     */
    static Dist quantiles(JsonObject o, boolean integer) {
        if (!o.has("lo") || !o.has("hi")) throw new IllegalArgumentException("quantiles: needs lo (p0) and hi (p100)");
        java.util.TreeMap<Double, Double> k = new java.util.TreeMap<>();
        k.put(0.0, req(o, "lo"));
        k.put(1.0, req(o, "hi"));
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            if (!e.getKey().matches("p\\d{1,2}")) continue;
            double p = Integer.parseInt(e.getKey().substring(1)) / 100.0;
            if (p <= 0) throw new IllegalArgumentException("quantiles: " + e.getKey() + " (use lo)");
            k.put(p, req(o, e.getKey()));
        }
        double[] p = new double[k.size()], q = new double[k.size()];
        int i = 0;
        for (Map.Entry<Double, Double> e : k.entrySet()) {
            p[i] = e.getKey();
            q[i++] = e.getValue();
        }
        return new Dist.Quantiles(p, q, integer);
    }

    /** 加载校验：未实现的写法加载失败（empiricalScaled 由 ContentRegistry 装表时先换掉） */
    static void check(JsonElement e) {
        // aim 档位表的 e0Deg 只写了中位数，sigma 待拟合（B1b）
        if (isDist(e) && e.getAsJsonObject().get("dist").getAsString().equals("lognormal") && !e.getAsJsonObject().has("sigma")) return;
        parse(e);
    }

    private static double req(JsonObject o, String key) {
        if (o.has(key) && o.get(key).isJsonObject() && o.getAsJsonObject(key).has(PER_UNIT)) {
            throw new IllegalArgumentException(o.get("dist").getAsString() + "." + key + ": perUnit not drawn yet (HabitDraw)");
        }
        if (!o.has(key) || !o.get(key).isJsonPrimitive()) throw new IllegalArgumentException(o.get("dist").getAsString() + ": missing " + key);
        return o.get(key).getAsDouble();
    }
}
