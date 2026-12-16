package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * S3 之前的最小分配钩子（docs/SKILLS.md §8.6）：一名兵创建时把档案习惯树里所有 {"perUnit": 分布} 换成抽到的数，
 * 之后这名兵一直用这棵树。档位由 TierChain 接着抽（param_layers §2.1）。
 * 每个 perUnit 一条独立随机流（种子 = 本兵抽签种子 × 键路径，stream），与树里其他键的有无、顺序无关：加 / 删 / 重排参数不改别的键的抽值
 * （11-04 前是一条共享流按 JSON 顺序抽，加一个 perUnit 全军重洗）；传入的流只取一个 nextLong 作抽签种子，之后的战斗流也与树结构无关。
 */
public final class HabitDraw {
    /** 抽完的档案和抽值记录（路径 → 值，按路径排序，日志与拟人统计用；类别型的值是下标，类别名另记在 labels） */
    public record Result(ResolvedProfile profile, Map<String, Double> drawn, Map<String, String> labels) {}

    /** perUnit 叶子的可选字段：最好的兵取的值（见 {@link #bestBotPins}） */
    public static final String BEST_BOT = "bestBot";

    private HabitDraw() {}

    /**
     * 习惯树里写了 bestBot 的 perUnit 叶子：路径 → 值。最好的兵（UnitDraw.bestBotForTests）抽签时直接取它；评测台与陪练把档 3 一方钉成它（TierPins.benchHabits），
     * 使拟真追加的每兵习惯（R1 knockShare、R5 postHitJump.p）在档 3 参照兵身上保持验过的现状
     */
    public static Map<String, Double> bestBotPins(ResolvedProfile profile) {
        Map<String, Double> out = new TreeMap<>();
        pins(profile.habitTree(), "", out);
        return out;
    }

    private static void pins(JsonElement node, String path, Map<String, Double> out) {
        if (!node.isJsonObject()) return;
        for (Map.Entry<String, JsonElement> e : node.getAsJsonObject().entrySet()) {
            String p = path.isEmpty() ? e.getKey() : path + "." + e.getKey();
            JsonElement v = e.getValue();
            if (v.isJsonObject() && v.getAsJsonObject().has(DistJson.PER_UNIT)) {
                // 类别习惯（如 bossLock.onHit）的 bestBot 是类别序号，只在抽签时用（resolve）；数值覆盖（预设 / 评测台）只认数值叶子，放进来会在 override 时抛异常
                if (v.getAsJsonObject().has(BEST_BOT) && !DistJson.isCategorical(v.getAsJsonObject().get(DistJson.PER_UNIT)))
                    out.put(p, v.getAsJsonObject().get(BEST_BOT).getAsDouble());
            } else pins(v, p, out);
        }
    }

    public static Result draw(ResolvedProfile profile, Rng rng) {
        long seed = rng.nextLong();
        JsonObject tree = profile.habitTree();
        Map<String, Double> drawn = new TreeMap<>();
        Map<String, String> labels = new TreeMap<>();
        resolve(tree, "", seed, drawn, labels, Spread.of(profile));
        return new Result(profile.withHabits(tree), drawn, labels);
    }

    /** 再走熟练度继承链（TierChain，param_layers §2.1）：底子与各键都用 seed 派生的独立流，不碰战斗流 */
    public static Result draw(ResolvedProfile profile, Rng rng, Function<String, int[]> spec, long seed) {
        return TierChain.apply(draw(profile, rng), seed, spec);
    }

    /**
     * 抽签项 path 的独立随机流：64 位 FNV-1a 散列路径、SplitMix64 收尾后与 seed 混合。同 (seed, path) 同流；与别的键无关。
     * Rng.Centre 打开时（最好的兵）照旧取分布中心
     */
    public static Rng stream(long seed, String path) {
        long h = 0xCBF29CE484222325L;
        for (int i = 0; i < path.length(); i++) {
            h ^= path.charAt(i);
            h *= 0x100000001B3L;
        }
        return Rng.seeded(mix(seed ^ mix(h)));
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** 深度优先改写树；每个 perUnit 用自己路径的流（同种子同档案 → 同结果） */
    private static void resolve(JsonElement node, String path, long seed, Map<String, Double> drawn, Map<String, String> labels, double h) {
        if (node.isJsonObject()) {
            JsonObject o = node.getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : o.entrySet()) {
                String p = path.isEmpty() ? e.getKey() : path + "." + e.getKey();
                JsonElement v = e.getValue();
                if (v.isJsonObject() && v.getAsJsonObject().has(DistJson.PER_UNIT)) {
                    JsonObject leaf = v.getAsJsonObject();
                    JsonElement spec = leaf.get(DistJson.PER_UNIT);
                    resolve(spec, p, seed, drawn, labels, h);
                    // 最好的兵（Rng.Centre）：叶子写了 bestBot 就取它，不取分布中心（档 3 已验过的现状，作者 11-01；拟真 R1 / R5）
                    double x = Rng.Centre.ON.get() && leaf.has(BEST_BOT) ? leaf.get(BEST_BOT).getAsDouble()
                            : DistJson.parse(Spread.apply(spec, h)).sample(stream(seed, p));
                    if (!Double.isFinite(x)) throw new IllegalStateException("perUnit " + p + " drew " + x);
                    drawn.put(p, x);
                    JsonPrimitive value = new JsonPrimitive(x);
                    if (DistJson.isCategorical(spec)) {
                        String label = DistJson.labels(spec.getAsJsonObject()).get((int) x);
                        labels.put(p, label);
                        value = new JsonPrimitive(label);
                    }
                    // 叶子形态 {perUnit, evidence, status} 换成 {value, evidence, status}，分布参数位置直接换成数（类别型换成类别名）
                    if (leaf.has("status") || leaf.has("evidence")) {
                        leaf.remove(DistJson.PER_UNIT);
                        leaf.add("value", value);
                    } else {
                        o.add(e.getKey(), value);
                    }
                } else {
                    resolve(v, p, seed, drawn, labels, h);
                }
            }
        } else if (node.isJsonArray()) {
            JsonArray a = node.getAsJsonArray();
            for (int i = 0; i < a.size(); i++) resolve(a.get(i), path + "." + i, seed, drawn, labels, h);
        }
    }
}
