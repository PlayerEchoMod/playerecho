package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.TreeMap;

/**
 * 步态与 2026-10-26 第 2 轮新增的每兵习惯（docs/NAVIGATION.md §5.1、SKILLS.md §8.6）：习惯树里 NODES 列出的节点有 draw 时，
 * 按其中每个分布项（JSON 顺序，非分布项如 evidence / status 跳过）抽一个值写成同节点下的同名叶子（类别型写类别名）。
 * 调用方给的随机流只取一个 nextLong 作种子，每项按路径各一条流（HabitDraw.stream）：加 / 删 / 重排节点或项都不改别的项的抽值。
 */
public final class GaitDraw {
    /** 这条随机流的种子 = 战斗流种子 ^ SEED */
    public static final long SEED = 0x6A17L;
    /** 有 draw 的节点（各项按路径独立成流，顺序不影响抽值） */
    static final String[] NODES = {"gait", "knows", "tap", "strafe.adTap", "crit.shieldJump", "home", "cutOff", "build", "encircle", "escapePearl", "escape", "windLunge", "edgeSneak", "bridgeRun", "spearFall", "retreatHp", "keepRange", "airEat", "chainDive", "maceDef", "drift", "bridgeLadder", "compose.march", "compose.lull", "shield.rhythm", "buildYield", "portalFollow", "free", "realism", "idle", "ceremony", "splash", "glideStyle", "elytraSpear", "waitOut", "xbowHop", "windSmash"};

    private GaitDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, Rng rng) {
        JsonObject tree = base.profile().habitTree();
        Map<String, Double> drawn = new TreeMap<>(base.drawn());
        Map<String, String> labels = new TreeMap<>(base.labels());
        boolean any = false;
        double h = Spread.of(base.profile());
        long seed = rng.nextLong();
        for (String path : NODES) {
            JsonObject node = node(tree, path);
            if (node == null || !node.has("draw")) continue;
            any = true;
            for (Map.Entry<String, JsonElement> e : node.getAsJsonObject("draw").entrySet()) {
                JsonElement spec = e.getValue();
                if (!DistJson.isDist(spec)) continue;
                String key = path + "." + e.getKey();
                double x = DistJson.parse(Spread.apply(spec, h)).sample(HabitDraw.stream(seed, key));
                if (DistJson.isCategorical(spec)) {
                    String label = DistJson.labels(spec.getAsJsonObject()).get((int) x);
                    node.add(e.getKey(), new JsonPrimitive(label));
                    labels.put(key, label);
                } else {
                    node.add(e.getKey(), new JsonPrimitive(x));
                    drawn.put(key, x);
                }
            }
        }
        if (!any) return base;
        ResolvedProfile p = base.profile().withHabits(tree);
        return new HabitDraw.Result(p, drawn, labels);
    }

    private static JsonObject node(JsonObject tree, String path) {
        JsonElement cur = tree;
        for (String seg : path.split("\\.")) {
            if (cur == null || !cur.isJsonObject()) return null;
            cur = cur.getAsJsonObject().get(seg);
        }
        return cur != null && cur.isJsonObject() ? cur.getAsJsonObject() : null;
    }
}
