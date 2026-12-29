package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.TreeMap;

/**
 * 背包事务节奏 inv.stepGap（first_principles_1104 S2-6）：每兵抽一次，按本兵 tier.&lt;inv.stepGapAtom&gt;（armorSwap）的档取
 * U{stepGapLo[档] .. stepGapHi[档]}，浮点档在相邻两档的上下界间线性插值；档 3 = 0（整个事务 1 tick）。
 * 用自己的随机流（seed ^ SEED），排在整条抽签链最后：不改动任何已有习惯的抽值。
 */
public final class InvPaceDraw {
    public static final long SEED = 0x57E96A9L;
    /** 潜影盒、末影箱手速（inv.container）的随机流 */
    static final long BOX_SEED = 0x2B0C5EEDL;

    private InvPaceDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, long seed) {
        JsonObject tree = base.profile().habitTree();
        if (!(tree.get("inv") instanceof JsonObject inv) || !inv.has("stepGapLo")) return base;
        double x = tier(tree, inv.get("stepGapAtom").getAsString());
        Rng pace = Rng.seeded(seed ^ SEED);
        double v = sample(inv.getAsJsonArray("stepGapLo"), inv.getAsJsonArray("stepGapHi"), x, pace);
        inv.addProperty("stepGap", v);
        var drawn = new TreeMap<>(base.drawn());
        drawn.put("inv.stepGap", v);
        if (inv.has("fetchLo")) {
            double f = Math.max(1, sample(inv.getAsJsonArray("fetchLo"), inv.getAsJsonArray("fetchHi"), x, pace));
            inv.addProperty("fetchTicks", f);
            drawn.put("inv.fetchTicks", f);
        }
        if (inv.get("container") instanceof JsonObject box) {
            Rng own = Rng.seeded(seed ^ BOX_SEED);
            for (String step : new String[]{"look", "click", "leave"}) {
                double t = sample(box.getAsJsonArray(step + "Lo"), box.getAsJsonArray(step + "Hi"), x, own);
                box.addProperty(step, t);
                drawn.put("inv.container." + step, t);
            }
        }
        return new HabitDraw.Result(base.profile().withHabits(tree), drawn, base.labels());
    }

    /** 档 x（截到 [0, 3]）下的整数抽值 */
    static double sample(JsonArray lo, JsonArray hi, double x, Rng rng) {
        x = Math.max(0, Math.min(lo.size() - 1, x));
        int t0 = (int) Math.floor(x);
        int t1 = Math.min(lo.size() - 1, t0 + 1);
        double u = x - t0;
        double a = lo.get(t0).getAsDouble() + u * (lo.get(t1).getAsDouble() - lo.get(t0).getAsDouble());
        double b = hi.get(t0).getAsDouble() + u * (hi.get(t1).getAsDouble() - hi.get(t0).getAsDouble());
        // 整数均匀：U{ceil(a)..floor(b)} 的连续版，端点不减半
        return Math.max(0, Math.min(Math.floor(b), Math.floor(a + rng.nextDouble() * (b - a + 1))));
    }

    private static double tier(JsonObject tree, String atom) {
        if (!(tree.get("tier") instanceof JsonObject t)) return 0;
        JsonElement e = t.get(atom);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : 0;
    }
}
