package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToIntFunction;

/**
 * 档内小数（docs/design/float_skill_design.md §1.2，AC-FSK-1）：全部抽签（含熟练度继承链 TierChain 的下限重抽）之后，每个数值叶子 tier.&lt;id&gt;（不含 base）
 * 加 u ~ U[0, 1)；处于 maxTier 的键不加（3 以上没有锚点）。每个键一条独立随机流（种子 = 兵种子 ^ SEED ^ 键名散列），不碰已有随机流。
 * 整数部分不变，所以现有 (int) 读档的门控结果不变；参数经 TierLerp 插值。
 */
public final class TierFrac {
    public static final long SEED = 0x7F1029L;

    /**
     * 测试开关（GameTest 启动时打开）：不加小数，并把 mistake.scale 写成 0，按整数档写的 GameTest 夹具结果不变（float_skill_design §5）；
     * 要看失误的测试在出兵后自己 override mistake.scale
     */
    public static volatile boolean testMode;

    private TierFrac() {}

    /** 键 → maxTier：有 skills/&lt;id&gt;.json 的按它的 maxTier，原子（mace / descend 的档）按 3 */
    public static ToIntFunction<String> maxTier(ContentRegistry reg) {
        return k -> reg.skills.containsKey(k) ? reg.skill(k).maxTier : 3;
    }

    public static HabitDraw.Result apply(HabitDraw.Result r, long seed, ToIntFunction<String> maxTier) {
        return apply(r, seed, maxTier, testMode);
    }

    static HabitDraw.Result apply(HabitDraw.Result r, long seed, ToIntFunction<String> maxTier, boolean test) {
        JsonObject tree = r.profile().habitTree();
        if (test) {
            JsonObject m = tree.has("mistake") && tree.get("mistake").isJsonObject() ? tree.getAsJsonObject("mistake") : new JsonObject();
            m.add("scale", new JsonPrimitive(0));
            tree.add("mistake", m);
            return new HabitDraw.Result(r.profile().withHabits(tree), r.drawn(), r.labels());
        }
        if (!tree.has("tier") || !tree.get("tier").isJsonObject()) return r;
        JsonObject tier = tree.getAsJsonObject("tier");
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : tier.entrySet())
            if (!e.getKey().equals("base") && e.getValue().isJsonPrimitive() && e.getValue().getAsJsonPrimitive().isNumber()) keys.add(e.getKey());
        Map<String, Double> drawn = new TreeMap<>(r.drawn());
        for (String k : keys) {
            double v = tier.get(k).getAsDouble();
            if (v < 0 || v >= maxTier.applyAsInt(k) || v != Math.floor(v)) continue;
            double x = v + Rng.seeded(seed ^ SEED ^ k.hashCode() * 0x9E3779B97F4A7C15L).nextDouble();
            tier.add(k, new JsonPrimitive(x));
            drawn.put("tier." + k, x);
        }
        return new HabitDraw.Result(r.profile().withHabits(tree), drawn, r.labels());
    }
}
