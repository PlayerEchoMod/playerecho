package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 阵营 habitSpread（记作 h，param_layers §5.2 表）：乘在个人习惯分布的离散度上，中心不变。
 * 对数正态 σ → h·σ；正态（含截断）sd → h·sd、截断区间不变；Beta(均值 m, 浓度 κ) κ' = (κ + 1) / h² − 1（方差乘 h²）；
 * 零膨胀：零的概率不变、非零部分按自身类型；Dirichlet 浓度 → 浓度 / h²；类别分布不乘。表里没有的类型（均匀、ex-Gaussian、经验分布）不乘。
 * h = 1 返回原对象，抽签逐位不变（AC-PARAM-10①）
 */
public final class Spread {
    /** κ' 的下限：h &gt; √(κ + 1) 时公式给出非正浓度，取一个很小的正数（分布贴近两端的伯努利） */
    static final double MIN_CONC = 1e-3;

    private Spread() {}

    public static double of(ResolvedProfile p) {
        JsonElement e = p.top("habitSpread");
        return e == null ? 1 : e.getAsDouble();
    }

    public static JsonElement apply(JsonElement spec, double h) {
        if (h == 1 || !DistJson.isDist(spec)) return spec;
        JsonObject o = spec.getAsJsonObject().deepCopy();
        switch (o.get("dist").getAsString()) {
            case "lognormal", "zeroInflatedLognormal" -> scale(o, "sigma", h);
            case "normal" -> scale(o, "sd", h);
            case "beta", "zeroInflatedBeta" -> {
                if (!num(o, "a") || !num(o, "b")) return spec;
                double a = o.get("a").getAsDouble(), b = o.get("b").getAsDouble(), k = a + b, m = a / k;
                double k2 = Math.max(MIN_CONC, (k + 1) / (h * h) - 1);
                o.addProperty("a", m * k2);
                o.addProperty("b", (1 - m) * k2);
            }
            default -> {
                return spec;
            }
        }
        return o;
    }

    private static void scale(JsonObject o, String key, double h) {
        if (num(o, key)) o.addProperty(key, o.get(key).getAsDouble() * h);
    }

    private static boolean num(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isNumber();
    }
}
