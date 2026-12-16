package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.TreeMap;

/**
 * 写死阈值改每兵数值习惯（param_layers §6、I16，作者 10-31 Q5「改」）：threshold.groups 每组抽一个倍数 m ~ LogNormal(中位 1, habitSpread × sigma)，
 * 组内每个路径 = 中心 × m 写回。成对阈值共用一个倍数，所以每兵的近门永远小于远门（10-31 审计 #9）；组与组之间各一条独立随机流。
 */
public final class ThresholdDraw {
    public static final long SEED = 0x7E5401DL;

    private ThresholdDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, long seed) {
        ResolvedProfile p = base.profile();
        JsonObject tree = p.habitTree();
        if (!tree.has("threshold")) return base;
        JsonObject th = tree.getAsJsonObject("threshold");
        double sigma = th.get("sigma").getAsDouble() * Spread.of(p);
        Map<String, Double> drawn = new TreeMap<>(base.drawn());
        for (Map.Entry<String, JsonElement> g : th.getAsJsonObject("groups").entrySet()) {
            // 组可以写成 {sigma, paths}：自带 σ 的每兵倍数（暴击出手时刻倍数 crit.delayScale σ 0.10，tier_table_mapping 协调者裁决 #1），同样乘 habitSpread、各自一条流
            JsonElement paths = g.getValue().isJsonObject() ? g.getValue().getAsJsonObject().get("paths") : g.getValue();
            double sg = g.getValue().isJsonObject() ? g.getValue().getAsJsonObject().get("sigma").getAsDouble() * Spread.of(p) : sigma;
            double m = Math.exp(sg * TierChain.stream(seed, SEED, g.getKey()).nextGaussian());
            drawn.put("threshold.m." + g.getKey(), m);
            for (JsonElement e : paths.getAsJsonArray()) {
                String path = e.getAsString();
                String[] seg = path.split("\\.");
                JsonObject node = tree;
                for (int i = 0; i < seg.length - 1; i++) node = node.getAsJsonObject(seg[i]);
                String leaf = seg[seg.length - 1];
                double v = node.get(leaf).getAsDouble() * m;
                node.add(leaf, new JsonPrimitive(v));
                drawn.put(path, v);
            }
        }
        return new HabitDraw.Result(p.withHabits(tree), drawn, base.labels());
    }
}
