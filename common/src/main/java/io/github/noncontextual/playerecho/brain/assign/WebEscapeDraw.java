package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.TreeMap;

/**
 * 脱网三选一的每兵习惯（vexbot_reference §2.4，0.8.6 第 6 项）：skills/webEscape.json 的 habits 段（做法权重、网未冲掉的耐心）抽进 webEscape.*。
 * 自己一条流（seed ^ SEED，每键按路径一条），已有的键（阵营 / 兵种层或 spec 写死的）不抽；加在整条链末尾，之前的抽值逐项不变
 */
public final class WebEscapeDraw {
    public static final long SEED = 0x3EBE5CL;

    private WebEscapeDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, long seed) {
        JsonObject tree = base.profile().habitTree();
        JsonObject node = tree.has("webEscape") && tree.get("webEscape").isJsonObject() ? tree.getAsJsonObject("webEscape") : new JsonObject();
        Map<String, Double> drawn = new TreeMap<>(base.drawn());
        ContentRegistry.get().skill("webEscape").json.getAsJsonObject("habits").entrySet().forEach(e -> {
            String key = e.getKey();
            if (node.has(key)) return;
            double value = DistJson.parse(Spread.apply(e.getValue(), Spread.of(base.profile()))).sample(HabitDraw.stream(seed ^ SEED, "webEscape." + key));
            node.addProperty(key, value);
            drawn.put("webEscape." + key, value);
        });
        tree.add("webEscape", node);
        return new HabitDraw.Result(base.profile().withHabits(tree), drawn, base.labels());
    }
}
