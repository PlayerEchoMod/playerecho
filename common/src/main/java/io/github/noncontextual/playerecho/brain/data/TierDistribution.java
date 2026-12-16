package io.github.noncontextual.playerecho.brain.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 档位份额、档表元数据和加载校验（param_layers §2.1）。 */
public final class TierDistribution {
    private TierDistribution() {}

    /** 键 → {tierShift, maxTier, assignMin}：有 skills/&lt;键&gt;.json 的取它，原子（没有技能文件）按 {0, 3, 0} */
    public static Function<String, int[]> skillSpec(ContentRegistry reg) {
        return k -> {
            if (!reg.skills.containsKey(k)) return new int[]{0, 3, 0};
            SkillDef d = reg.skill(k);
            return new int[]{JsonReq.valueOrDefault(d.json, "tierShift", "skill.tierShift").getAsInt(), d.maxTier,
                    JsonReq.valueOrDefault(d.json, "assignMin", "skill.assignMin").getAsInt()};
        };
    }

    /** 阵营下限（层顶 floor，全局 0） */
    public static int floor(ResolvedProfile p) {
        JsonElement e = p.top("floor");
        return e == null ? 0 : e.getAsInt();
    }

    /** 各层 add 之和：每层的 tier.&lt;键&gt;.add 加该层 tierAll */
    public static int add(ResolvedProfile p, String k) {
        int a = 0;
        for (JsonObject layer : p.layers()) {
            if (layer.has("tierAll")) a += layer.get("tierAll").getAsInt();
            JsonElement t = layer.get("tier");
            if (t != null && t.isJsonObject() && t.getAsJsonObject().has(k)) a += t.getAsJsonObject().getAsJsonObject(k).get("add").getAsInt();
        }
        return a;
    }

    /** 不加下限时各档的概率 P(t)，只记 [lo, hi]：底子 + 偏科 + shift 高于 hi 的记在 hi，低于 lo 的不记 */
    public static double[] shares(JsonObject pyr, JsonObject jit, int shift, int lo, int hi) {
        double[] p = new double[4];
        double sp = 0, sj = 0;
        for (Map.Entry<String, JsonElement> b : pyr.entrySet()) sp += b.getValue().getAsDouble();
        for (Map.Entry<String, JsonElement> j : jit.entrySet()) sj += j.getValue().getAsDouble();
        for (Map.Entry<String, JsonElement> b : pyr.entrySet()) {
            for (Map.Entry<String, JsonElement> j : jit.entrySet()) {
                int t = Math.min(hi, Integer.parseInt(b.getKey()) + Integer.parseInt(j.getKey()) + shift);
                if (t >= lo) p[t] += b.getValue().getAsDouble() / sp * j.getValue().getAsDouble() / sj;
            }
        }
        return p;
    }

    /**
     * 加载校验（param_layers §2.1 末段）：金字塔 / 抖动的权重须非负、和为正（全 0 时归一得 NaN，抽签会静默落到最后一档）；
     * 每个（阵营, 兵种, 键）在每个难度预设平移后的金字塔下算区间内"不加下限时"的份额，和为 0 → 错误（预设会去掉某档，
     * 例：新兵没有档 3，老兵下合法的组合在新兵下可能没有质量）；下限高于上限 → 提示（取上限，不算错）
     */
    public static void check(ContentRegistry reg, List<String> errors, List<String> warnings) {
        Function<String, int[]> spec = skillSpec(reg);
        for (String f : reg.factionIds()) {
            for (String rank : reg.rankIds(f)) {
                ResolvedProfile p = reg.unit(f, rank);
                JsonElement keys = p.top("tierKeys");
                if (keys == null) continue;
                String where = "factions/" + f + ".json: ranks." + rank;
                JsonElement pyr = p.top("pyramid"), jit = p.top("jitter");
                if (pyr == null || jit == null) {
                    errors.add(where + ": no pyramid / jitter");
                    continue;
                }
                if (!weights(pyr.getAsJsonObject(), where + ": pyramid", errors) | !weights(jit.getAsJsonObject(), where + ": jitter", errors)) continue;
                int floor = floor(p);
                for (JsonElement e : keys.getAsJsonArray()) {
                    String k = e.getAsString();
                    int[] sm = spec.apply(k);
                    int lo = Math.max(floor, sm[2]), hi = Math.min(3, sm[1]);
                    if (lo > hi) {
                        warnings.add(where + ": tier " + k + " floor " + lo + " above max " + hi + ", takes " + hi);
                        continue;
                    }
                    int shift = sm[0] + add(p, k);
                    for (Difficulty.Preset preset : Difficulty.Preset.values()) {
                        double sum = 0;
                        for (double v : shares(Difficulty.apply(pyr.getAsJsonObject(), preset), jit.getAsJsonObject(), shift, lo, hi)) sum += v;
                        if (!(sum > 0)) {
                            errors.add(where + ": tier " + k + " has no mass in [" + lo + ", " + hi + "] under difficulty " + preset.id);
                            break;
                        }
                    }
                }
            }
        }
    }

    /** 权重表：每个值是非负有限数、和为正 */
    private static boolean weights(JsonObject w, String where, List<String> errors) {
        double sum = 0;
        for (Map.Entry<String, JsonElement> e : w.entrySet()) {
            double v = e.getValue().getAsDouble();
            if (!(v >= 0) || Double.isInfinite(v)) {
                errors.add(where + "." + e.getKey() + ": weight must be a finite number >= 0");
                return false;
            }
            sum += v;
        }
        if (!(sum > 0)) errors.add(where + ": weights sum to 0");
        return sum > 0;
    }
}
