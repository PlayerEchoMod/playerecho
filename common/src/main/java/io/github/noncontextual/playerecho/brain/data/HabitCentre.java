package io.github.noncontextual.playerecho.brain.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.Rng;

import java.util.HashMap;
import java.util.Map;

/**
 * 偏好 → 使用代价的参考值（UESC1216，utility_unify_1211.md「近似平手」节）：把一名 Bot 的数值习惯换成 defaults.json 里这个习惯人群分布的中心再算一遍偏好，
 * 偏好不低于它的不扣代价。中心 = 零膨胀分布取非零部分（Beta 取均值），其余按分布中位（Rng.Centre）；defaults 里不是每兵分布的（定值、类别、参数再抽的）照这名 Bot 自己的值。
 * 阵营 / 兵种层改过的分布不看（参考值按全局人群）
 */
public final class HabitCentre implements HabitView {
    private static final PerRegistry<Map<String, Double>> CENTRES = new PerRegistry<>(r -> centres(r.defaultHabits(), r.defaultsBlock("habits")));
    private final HabitView h;

    /** h 可为 null（单测）：没有中心的习惯回 fallback */
    public HabitCentre(HabitView h) {
        this.h = h;
    }

    @Override
    public double num(String path, double fallback) {
        Double c = CENTRES.get().get(path);
        return c != null ? c : h == null ? fallback : h.num(path, fallback);
    }

    @Override
    public double required(String path) {
        Double c = CENTRES.get().get(path);
        return c != null ? c : h == null ? HabitView.super.required(path) : h.required(path);
    }

    @Override
    public String str(String path, String fallback) {
        return h == null ? fallback : h.str(path, fallback);
    }

    static double centre(Dist d) {
        return switch (d) {
            case Dist.ZeroInflatedBeta z -> z.a() / (z.a() + z.b());
            case Dist.ZeroInflated z -> centre(z.inner());
            case Dist.Beta b -> b.a() / (b.a() + b.b());
            case Dist.Clamped c -> Math.clamp(centre(c.inner()), c.lo(), c.hi());
            default -> d.sample(Rng.Centre.RNG);
        };
    }

    /** 参数都是直接写的数（参数本身每兵再抽的、按桶的不算，照这名 Bot 自己的值） */
    private static boolean flat(JsonObject dist) {
        return dist.entrySet().stream().allMatch(e -> e.getValue().isJsonPrimitive() || e.getKey().equals("streamAs"));
    }

    private static Map<String, Double> centres(Map<String, JsonElement> defaults, JsonObject tree) {
        Map<String, Double> out = new HashMap<>();
        defaults.forEach((path, node) -> {
            JsonElement shape = node instanceof JsonObject o && o.has(DistJson.PER_UNIT) ? o.get(DistJson.PER_UNIT) : node;
            if (numeric(shape)) out.put(path, centre(DistJson.parse(shape)));
        });
        draws(tree, "", out);
        return Map.copyOf(out);
    }

    /** 「draw」节点里的分布写回同级（GaitDraw 一类），「habits」下的键已是全路径（MaceDraw）：原处那个数只是占位，中心按分布算 */
    private static void draws(JsonObject node, String prefix, Map<String, Double> out) {
        for (var e : node.entrySet()) {
            if (!(e.getValue() instanceof JsonObject o) || DistJson.isDist(o)) continue;
            if (e.getKey().equals("draw")) {
                drawn(o, prefix, out);
                if (o.get("habits") instanceof JsonObject full) drawn(full, "", out);
            } else draws(o, prefix + e.getKey() + ".", out);
        }
    }

    private static void drawn(JsonObject node, String prefix, Map<String, Double> out) {
        for (var item : node.entrySet()) if (numeric(item.getValue())) out.put(prefix + item.getKey(), centre(DistJson.parse(item.getValue())));
    }

    private static boolean numeric(JsonElement shape) {
        return DistJson.isDist(shape) && !DistJson.isCategorical(shape) && flat(shape.getAsJsonObject());
    }
}
