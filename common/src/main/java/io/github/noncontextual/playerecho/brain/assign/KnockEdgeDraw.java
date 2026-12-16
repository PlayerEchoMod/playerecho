package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.data.DistJson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.TreeMap;

/**
 * 击退流的触及边缘 knock.edge（R4-10，design/v3_fixes_1105.md）：每兵抽一次，按本兵 tier.&lt;knock.edge.atom&gt;（sprintReset）的档取 byTier[档] 的截断正态，
 * 浮点档在相邻两档的 mu / sd / lo / hi 间线性插值；离散度乘阵营 habitSpread。
 * 用自己的随机流（seed ^ SEED，按路径），排在整条抽签链最后（档内小数之后）：不改动任何已有习惯的抽值。
 */
public final class KnockEdgeDraw {
    public static final long SEED = 0xED6EL;
    private static final String[] KEYS = {"mu", "sd", "lo", "hi"};

    private KnockEdgeDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, long seed) {
        JsonObject tree = base.profile().habitTree();
        if (!(tree.get("knock") instanceof JsonObject knock) || !(knock.get("edge") instanceof JsonObject edge) || !(edge.get("byTier") instanceof JsonArray byTier))
            return base;
        double x = tier(tree, edge.has("atom") ? edge.get("atom").getAsString() : "sprintReset");
        JsonObject spec = spec(byTier, x);
        double v = DistJson.parse(Spread.apply(spec, Spread.of(base.profile()))).sample(HabitDraw.stream(seed ^ SEED, "knock.edge"));
        edge.addProperty("value", v);
        var drawn = new TreeMap<>(base.drawn());
        drawn.put("knock.edge", v);
        return new HabitDraw.Result(base.profile().withHabits(tree), drawn, base.labels());
    }

    /** 档 x（截到表的范围）下的分布：相邻两档逐项线性插值 */
    static JsonObject spec(JsonArray byTier, double x) {
        x = Math.max(0, Math.min(byTier.size() - 1, x));
        int t0 = (int) Math.floor(x), t1 = Math.min(byTier.size() - 1, t0 + 1);
        double u = x - t0;
        JsonObject a = byTier.get(t0).getAsJsonObject(), b = byTier.get(t1).getAsJsonObject();
        JsonObject out = a.deepCopy();
        for (String k : KEYS)
            if (a.has(k) && b.has(k)) out.addProperty(k, a.get(k).getAsDouble() + u * (b.get(k).getAsDouble() - a.get(k).getAsDouble()));
        return out;
    }

    private static double tier(JsonObject tree, String atom) {
        if (!(tree.get("tier") instanceof JsonObject t)) return 0;
        JsonElement e = t.get(atom);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : 0;
    }
}
