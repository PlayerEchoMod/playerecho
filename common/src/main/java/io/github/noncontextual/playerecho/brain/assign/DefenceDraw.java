package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.TreeMap;

/**
 * 0.8.0 part 7 防锤 / 风格漂移的抽值收尾（design/mace_defence_drift_design.md A5 / A6 / B4），紧跟 GaitDraw，不抽随机数。
 * maceDef.mainTotemUse 不在这里改：副手按效用换（UESC1216），用的时候 MaceDefence 看副手实际放的是不是图腾。
 * <ul>
 * <li>drift.k = drift.kOn × drift.kMag（零膨胀，P(0) = 1 − drift.draw.kOn.p；12-07 默认 p = 0 关闭，design/wemmbu_1207.md）。</li>
 * </ul>
 * tier.maceDefence / drift / bridge 0.8.3 起走统一继承链（TierChain，param_layers §2.1），不再按 tier.base + tierJitter 另算。
 */
public final class DefenceDraw {
    private DefenceDraw() {}

    public static HabitDraw.Result apply(HabitDraw.Result r) {
        ResolvedProfile p = r.profile();
        JsonObject tree = p.habitTree();
        if (!tree.has("drift")) return r;
        Map<String, Double> drawn = new TreeMap<>(r.drawn());
        JsonObject d = tree.getAsJsonObject("drift");
        if (d.has("kOn") && d.has("kMag")) {
            double k = d.get("kOn").getAsDouble() * d.get("kMag").getAsDouble();
            d.add("k", new JsonPrimitive(k));
            drawn.put("drift.k", k);
        }
        return new HabitDraw.Result(p.withHabits(tree), drawn, r.labels());
    }
}
