package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * 熟练度继承链（docs/design/param_layers.md §2.1，一兵一底子）：底子从阵营金字塔（经难度预设平移）抽一次，写进兵的数据 tier.base；
 * 层顶 tierKeys 里每个键 t = 底子 + 偏科 + tierShift + 各层 add（tier.&lt;键&gt;.add 与 tierAll 逐层相加），限到 [max(下限, assignMin), min(3, maxTier)]：
 * 高于上限取上限；低于下限在区间内按"不加下限时"各档的相对份额重抽（不截断）；下限高于上限时取上限。
 * 底子、每个键的偏科、重抽各一条独立随机流（种子 = 兵种子 ^ 常数 ^ 键名散列），加键不改别的键；不用战斗流：perUnit 抽值的消耗随 habitSpread 变
 * （Beta 拒绝抽样），底子放在战斗流上会让 habitSpread 改动档位（AC-PARAM-10④）。
 */
public final class TierChain {
    public static final long JITTER = 0x7F1031L, BASE = 0x7F103BL;
    /** 重抽流的常数沿用 0.7.9 起的下限重抽（AC-ARMY-2） */
    public static final long REDRAW = 0x7F1004L;

    private TierChain() {}

    public static HabitDraw.Result apply(HabitDraw.Result r, long seed, Function<String, int[]> spec) {
        ResolvedProfile p = r.profile();
        JsonElement keys = p.top("tierKeys");
        if (keys == null) return r;
        JsonObject tree = p.habitTree();
        JsonObject tier = tree.has("tier") && tree.get("tier").isJsonObject() ? tree.getAsJsonObject("tier") : new JsonObject();
        tree.add("tier", tier);
        Map<String, Double> drawn = new TreeMap<>(r.drawn());
        JsonObject pyr = Difficulty.apply(p.top("pyramid").getAsJsonObject()), jit = p.top("jitter").getAsJsonObject();
        boolean perfect = Difficulty.current().compareTo(Difficulty.Preset.PERFECT) >= 0;
        int floor = TierDistribution.floor(p);
        int base = drawBase(pyr, seed);
        tier.addProperty("base", base);
        // 完全体标记（G7 / C6）：生成时预设为完全体的兵，技能据此保留完全体行为（如百分百破盾）；不消耗随机数
        if (perfect) tier.addProperty("perfect", 1);
        drawn.put("tier.base", (double) base);
        for (JsonElement e : keys.getAsJsonArray()) {
            String k = e.getAsString();
            int[] sm = spec.apply(k);
            int shift = sm[0] + TierDistribution.add(p, k), lo = Math.max(floor, sm[2]), hi = Math.min(3, sm[1]);
            int t = base + pick(jit, stream(seed, JITTER, k)) + shift;
            // 完全体（G7）：每个原子取允许的最高档；仍照常消耗 jitter 流（上一行），其他预设的抽签不受影响
            if (perfect) t = Math.max(lo, hi);
            if (lo > hi || t > hi) t = hi;
            else if (t < lo) t = redraw(TierDistribution.shares(pyr, jit, shift, lo, hi), lo, stream(seed, REDRAW, k), p.id + " " + k);
            tier.addProperty(k, t);
            drawn.put("tier." + k, (double) t);
        }
        return new HabitDraw.Result(p.withHabits(tree), drawn, r.labels());
    }

    /** 底子：按 pyr（已经难度预设平移或个体卡钉过）抽一次，底子自己一条流 */
    public static int drawBase(JsonObject pyr, long seed) {
        return pick(pyr, stream(seed, BASE, "base"));
    }

    /** 在 [lo, 3] 里按 p 的相对份额抽；份额全为 0 时加载校验已拒（check），这里再遇到就是数据没过校验 */
    static int redraw(double[] p, int lo, Rng rng, String what) {
        double sum = 0;
        for (int t = lo; t < p.length; t++) sum += p[t];
        if (sum <= 0) throw new IllegalStateException("tier " + what + ": no mass in [" + lo + ", 3]");
        double r = rng.nextDouble() * sum;
        int last = lo;
        for (int t = lo; t < p.length; t++) {
            if (p[t] <= 0) continue;
            last = t;
            r -= p[t];
            if (r < 0) return t;
        }
        return last;
    }

    static Rng stream(long seed, long salt, String key) {
        return Rng.seeded(seed ^ salt ^ key.hashCode() * 0x9E3779B97F4A7C15L);
    }

    /** 按权重抽一个键（键是整数），按 JSON 键顺序累加 */
    static int pick(JsonObject weights, Rng rng) {
        double sum = 0;
        for (Map.Entry<String, JsonElement> e : weights.entrySet()) sum += e.getValue().getAsDouble();
        double r = rng.nextDouble() * sum;
        int last = 0;
        for (Map.Entry<String, JsonElement> e : weights.entrySet()) {
            last = Integer.parseInt(e.getKey());
            r -= e.getValue().getAsDouble();
            if (r < 0) return last;
        }
        return last;
    }
}
