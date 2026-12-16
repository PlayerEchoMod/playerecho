package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import com.google.gson.JsonObject;
import java.util.Map;
import java.util.TreeMap;

/** 每兵一次，独立随机流（取一个 nextLong 作种子，每键按路径一条流）；参数依据 docs/COLLAB.md §4（推理值）。 */
public final class CrowdDraw {
    public static final long SEED = 0x5BC011ABL;
    private CrowdDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, Rng rng) {
        JsonObject tree = base.profile().habitTree();
        JsonObject crowd = tree.has("crowd") ? tree.getAsJsonObject("crowd") : new JsonObject();
        Map<String, Double> drawn = new TreeMap<>(base.drawn());
        long seed = rng.nextLong();
        ContentRegistry.get().skill("crowd").json.getAsJsonObject("habits").entrySet().forEach(e -> {
            String key = e.getKey();
            if (crowd.has(key)) return;
            double value = DistJson.parse(Spread.apply(e.getValue(), Spread.of(base.profile()))).sample(HabitDraw.stream(seed, "crowd." + key));
            crowd.addProperty(key, value);
            drawn.put("crowd." + key, value);
        });
        tree.add("crowd", crowd);
        return new HabitDraw.Result(base.profile().withHabits(tree), drawn, base.labels());
    }
}
