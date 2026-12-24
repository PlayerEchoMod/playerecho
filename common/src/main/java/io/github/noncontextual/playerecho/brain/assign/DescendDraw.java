package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.TreeMap;

/**
 * 下高处的每兵习惯（docs/DESCEND.md §5）：习惯树有 descend.draw 时，按 hesitate 分布抽 descend.hesitate（做法选择归 Descents + RouteScorer）。原子的档 0.8.3 起走统一继承链（TierChain，param_layers §2.1），这里不再另抽底子。
 * 用调用方给的另一条随机流，所以加这项不改变 HabitDraw 已有的抽签序列。
 */
public final class DescendDraw {
    /** 下高处随机流的种子 = 战斗流种子 ^ SEED */
    public static final long SEED = 0x5DEECE66DL;

    private DescendDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, Rng rng) {
        JsonObject tree = base.profile().habitTree();
        Map<String, Double> drawn = new TreeMap<>(base.drawn());
        if (!apply(tree, rng, drawn, Spread.of(base.profile()))) return base;
        ResolvedProfile p = base.profile().withHabits(tree);
        return new HabitDraw.Result(p, drawn, base.labels());
    }

    /** 改写 tree；没有 descend.draw 返回 false */
    static boolean apply(JsonObject tree, Rng rng, Map<String, Double> drawn, double h) {
        if (!tree.has("descend") || !tree.getAsJsonObject("descend").has("draw")) return false;
        JsonObject desc = tree.getAsJsonObject("descend");
        JsonObject d = desc.getAsJsonObject("draw");
        // 调用方的流只取一个种子，每项按路径一条流（HabitDraw.stream）：加项不移动别的项
        long seed = rng.nextLong();
        double hes = DistJson.parse(d.get("hesitate")).sample(HabitDraw.stream(seed, "descend.hesitate"));
        desc.add("hesitate", new JsonPrimitive(hes));
        drawn.put("descend.hesitate", hes);
        // 失足自救的每兵权重（AC-WEIGHT-1）：基础权重 × 对数正态倍数，每个权重按路径一条流
        if (tree.has("fallRescue") && tree.getAsJsonObject("fallRescue").has("w")) {
            JsonObject fr = tree.getAsJsonObject("fallRescue");
            double sigma = JsonReq.valueOrDefault(fr, "sigma", "fallRescue.sigma").getAsDouble() * h;
            JsonObject unit = new JsonObject();
            for (Map.Entry<String, JsonElement> e : fr.getAsJsonObject("w").entrySet()) {
                double v = e.getValue().getAsDouble() * Math.exp(sigma * HabitDraw.stream(seed, "fallRescue.unit." + e.getKey()).nextGaussian());
                unit.add(e.getKey(), new JsonPrimitive(v));
                drawn.put("fallRescue.unit." + e.getKey(), v);
            }
            fr.add("unit", unit);
        }
        // 虚空自救的每兵权重（AC-END-2，0.8.2 末地）：同上
        if (tree.has("voidRescue") && tree.getAsJsonObject("voidRescue").has("w")) {
            JsonObject vr = tree.getAsJsonObject("voidRescue");
            double sigma = JsonReq.valueOrDefault(vr, "sigma", "voidRescue.sigma").getAsDouble() * h;
            JsonObject unit = new JsonObject();
            for (Map.Entry<String, JsonElement> e : vr.getAsJsonObject("w").entrySet()) {
                double v = e.getValue().getAsDouble() * Math.exp(sigma * HabitDraw.stream(seed, "voidRescue.unit." + e.getKey()).nextGaussian());
                unit.add(e.getKey(), new JsonPrimitive(v));
                drawn.put("voidRescue.unit." + e.getKey(), v);
            }
            vr.add("unit", unit);
        }
        return true;
    }
}
