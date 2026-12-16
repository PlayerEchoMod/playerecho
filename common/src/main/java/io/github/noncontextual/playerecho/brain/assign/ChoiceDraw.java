package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.TreeMap;

/**
 * 候选权重的每兵倍数（AC-WEIGHT-4）：习惯树有 choiceJitter 时，
 * <ul>
 * <li>prefs 表（choiceJitter.prefs 列出的表名）里出现过的每个候选抽一个倍数 LogNormal(1, prefsSigma)，写成 prefsUnit.&lt;表&gt;.&lt;候选&gt;，
 *     ResolvedProfile.prefs 取表时乘上；</li>
 * <li>物品 / 做法选择表（choiceJitter.items 列出的习惯路径）的每个数值项乘 LogNormal(1, itemSigma) 写回。</li>
 * </ul>
 * 每个"表 | 候选"一条独立随机流（种子 = 兵的种子 ^ SEED ^ 名字散列）：不消耗任何已有随机流，加候选也不改别的候选的倍数。
 */
public final class ChoiceDraw {
    public static final long SEED = 0x43484F49L;

    private ChoiceDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, long seed) {
        JsonObject tree = base.profile().habitTree();
        if (!tree.has("choiceJitter")) return base;
        JsonObject cj = tree.getAsJsonObject("choiceJitter");
        double h = Spread.of(base.profile()), sp = cj.get("prefsSigma").getAsDouble() * h, si = cj.get("itemSigma").getAsDouble() * h;
        Map<String, Double> drawn = new TreeMap<>(base.drawn());
        JsonObject unit = new JsonObject();
        for (JsonElement t : cj.getAsJsonArray("prefs")) {
            String table = t.getAsString();
            JsonObject row = new JsonObject();
            for (String cand : base.profile().prefCandidates(table)) {
                double m = Math.exp(sp * stream(seed, table + "|" + cand).nextGaussian());
                row.add(cand, new JsonPrimitive(m));
                drawn.put("prefsUnit." + table + "." + cand, m);
            }
            unit.add(table, row);
        }
        tree.add("prefsUnit", unit);
        for (JsonElement p : cj.getAsJsonArray("items")) {
            String path = p.getAsString();
            JsonObject node = node(tree, path);
            if (node == null) continue;
            for (Map.Entry<String, JsonElement> e : node.entrySet()) {
                JsonElement v = e.getValue();
                if (v.isJsonObject() && v.getAsJsonObject().has("value")) v = v.getAsJsonObject().get("value");
                if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) continue;
                double w = v.getAsDouble() * Math.exp(si * stream(seed, path + "|" + e.getKey()).nextGaussian());
                node.add(e.getKey(), new JsonPrimitive(w));
                drawn.put(path + "." + e.getKey(), w);
            }
        }
        return new HabitDraw.Result(base.profile().withHabits(tree), drawn, base.labels());
    }

    static Rng stream(long seed, String key) {
        return Rng.seeded(seed ^ SEED ^ key.hashCode() * 0x9E3779B97F4A7C15L);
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
