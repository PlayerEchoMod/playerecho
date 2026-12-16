package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.Dist;

import java.util.function.DoubleSupplier;

/** 某技能在本兵当前档位下的参数（skills/&lt;id&gt;.json 的 tiers 一格）；档 0 时技能门控为假，不会拿到它 */
public interface ProfParams {
    /** 档位 1..maxTier；共用段为 −1 */
    int tier();

    String method();

    Dist dist(String key);

    double num(String key, double fallback);

    /** 数在 JSON：缺键抛（DataSingleSourceTest） */
    default double need(String key) {
        double v = num(key, Double.NaN);
        if (Double.isNaN(v)) throw new IllegalArgumentException("no numeric param '" + key + "'");
        return v;
    }

    default double need(String key, DoubleSupplier builtIn) {
        double v = num(key, Double.NaN);
        return Double.isNaN(v) ? builtIn.getAsDouble() : v;
    }
}
