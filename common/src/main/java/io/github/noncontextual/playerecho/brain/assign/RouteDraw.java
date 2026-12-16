package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.TreeMap;

/**
 * O11 选路打分的每兵倍数（movement_fit_o11 §3.3 的 assign/*Draw 机制）：skills/routeScore.json 的 habits 段（wR、wE、fly、tau 倍数）抽进 route.*。
 * 自己一条流（seed ^ SEED，每键按路径一条），已有的键不抽；加在整条链末尾，之前的抽值逐项不变
 */
public final class RouteDraw {
    public static final long SEED = 0x80E7EL;

    private RouteDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, long seed) {
        JsonObject tree = base.profile().habitTree();
        JsonObject node = tree.has("route") && tree.get("route").isJsonObject() ? tree.getAsJsonObject("route") : new JsonObject();
        Map<String, Double> drawn = new TreeMap<>(base.drawn());
        ContentRegistry.get().skill("routeScore").json.getAsJsonObject("habits").entrySet().forEach(e -> {
            String key = e.getKey();
            if (node.has(key)) return;
            double value = DistJson.parse(Spread.apply(e.getValue(), Spread.of(base.profile()))).sample(HabitDraw.stream(seed ^ SEED, "route." + key));
            node.addProperty(key, value);
            drawn.put("route." + key, value);
        });
        tree.add("route", node);
        return new HabitDraw.Result(base.profile().withHabits(tree), drawn, base.labels());
    }
}
