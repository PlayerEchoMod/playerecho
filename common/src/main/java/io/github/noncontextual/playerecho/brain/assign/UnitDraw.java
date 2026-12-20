package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import com.google.gson.JsonObject;

/**
 * 出兵时整条习惯抽签链：一名兵一棵树、一个底子（param_layers §2.1、§7 I2 / I9）。每名单位在 BotUnit 里抽一次（士兵侧种子），
 * 宿主与锤战技能包直接用这棵。
 * rng 是兵的战斗流，抽完接着给兵用，所以由调用方传入；其余各步各用 seed 派生的独立随机流。
 */
public final class UnitDraw {
    private UnitDraw() {}

    /** 解析层 = 全局 → 阵营顶层 → ranks.&lt;rank&gt; */
    /**
     * 只在 GameTest 里设（协调者 10-31：能力类必过测试跑"最好的兵"）：true 时出兵的习惯一律取总体中心（Rng.Centre），
     * 熟练度继承链里每个档位键取它能到的最高档（min(3, maxTier)）
     */
    public static volatile boolean bestBotForTests;

    public static HabitDraw.Result draw(ContentRegistry reg, String faction, String rank, Rng rng, long seed) {
        return draw(reg, faction, rank, null, rng, seed);
    }

    /** 时期在构造时确定；切换时期不重写现役档案。 */
    public static HabitDraw.Result draw(ContentRegistry reg, String faction, String rank, String era, Rng rng, long seed) {
        return draw(reg, faction, rank, era, rng, seed, java.util.Map.of());
    }

    public static HabitDraw.Result draw(ContentRegistry reg, String faction, String rank, String era, Rng rng, long seed, java.util.Map<String, ?> pins) {
        return draw(reg, Repertoire.apply(reg.unit(faction, rank, era), faction, rank), rng, seed, pins);
    }

    /** 已解析好的档案（内置打法自带的层 + 它写明的打法表一节，UnitSpec 出兵走这里）；p 不再改 */
    public static HabitDraw.Result draw(ContentRegistry reg, ResolvedProfile p, Rng rng, long seed, java.util.Map<String, ?> pins) {
        if (!bestBotForTests) return drawRandom(reg, p, rng, seed, pins);
        Rng.Centre.ON.set(true);
        try {
            HabitDraw.Result r = drawRandom(reg, p, Rng.Centre.RNG, seed, pins);
            JsonObject tree = r.profile().habitTree();
            if (tree.has("tier") && tree.get("tier").isJsonObject()) {
                JsonObject tier = tree.getAsJsonObject("tier");
                var spec = TierDistribution.skillSpec(reg);
                for (String k : new java.util.ArrayList<>(tier.keySet()))
                    if (!k.equals("base") && tier.get(k).isJsonPrimitive() && tier.get(k).getAsJsonPrimitive().isNumber())
                        tier.addProperty(k, Math.min(3, spec.apply(k)[1]));
                tier.addProperty("base", 3);
            }
            // 档改成最高档之后重抽节奏（档 3 = 0）与击退流的触及边缘（按档）
            return KnockEdgeDraw.draw(InvPaceDraw.draw(new HabitDraw.Result(r.profile().withHabits(tree), r.drawn(), r.labels()), seed), seed);
        } finally {
            Rng.Centre.ON.set(false);
        }
    }

    private static HabitDraw.Result drawRandom(ContentRegistry reg, ResolvedProfile p, Rng rng, long seed, java.util.Map<String, ?> pins) {
        // 下高处、步态、人群的习惯各用另一条随机流（docs/DESCEND.md §5、NAVIGATION.md §5.1）；锤兵的开局份额与习惯同理（MACE.md §6.1）
        // 候选权重的每兵倍数（AC-WEIGHT-4）、阈值倍数（I16）、档内小数（AC-FSK-1）各键一条独立随机流，小数排在最后
        HabitDraw.Result h;
        if (pins.containsKey("tier.base")) {
            var base = HabitDraw.draw(p, rng);
            var tree = base.profile().habitTree();
            var tier = new JsonObject();
            var drawn = new java.util.TreeMap<>(base.drawn());
            pins.forEach((key, value) -> {
                if (key.startsWith("tier.") && value instanceof Number n) {
                    tier.addProperty(key.substring(5), n);
                    drawn.put(key, n.doubleValue());
                }
            });
            tree.add("tier", tier);
            h = new HabitDraw.Result(base.profile().withHabits(tree), drawn, base.labels());
        } else h = HabitDraw.draw(p, rng, TierDistribution.skillSpec(reg), seed);
        h = GaitDraw.draw(DescendDraw.draw(h, Rng.seeded(seed ^ DescendDraw.SEED)), Rng.seeded(seed ^ GaitDraw.SEED));
        h = IdleFidgetDraw.apply(h);
        h = MaceDraw.draw(CrowdDraw.draw(DefenceDraw.apply(h), Rng.seeded(seed ^ CrowdDraw.SEED)), Rng.seeded(seed ^ MaceDraw.SEED), seed);
        // 背包事务节奏排在最后、自己一条流（S2-6）
        // 脱网的做法权重（0.8.6 第 6 项）自己一条流，接在搭路之后、背包节奏之前；只加键，之前的抽值不变
        // 击退流的触及边缘（R4-10）按档抽，排在最后、自己一条流
        // O11 选路打分的每兵倍数（route.*）排在最后、自己一条流
        return RouteDraw.draw(KnockEdgeDraw.draw(InvPaceDraw.draw(WebEscapeDraw.draw(RoadDraw.draw(TierFrac.apply(ThresholdDraw.draw(ChoiceDraw.draw(h, seed), seed), seed, TierFrac.maxTier(reg)),seed), seed), seed), seed), seed);
    }

    /** 档案地址（三段或 neutral）；其余一段写法 = NULL 的兵种：soldier / general / commander / slicee */
    public static HabitDraw.Result unit(ContentRegistry reg, String rank, Rng rng, long seed) {
        String[] path = rank.split("/", -1);
        return path.length == 3 ? draw(reg, path[0], path[2].isEmpty() ? null : path[2], path[1].isEmpty() ? null : path[1], rng, seed)
                : rank.equals(ContentRegistry.NEUTRAL) ? draw(reg, rank, null, rng, seed) : draw(reg, ContentRegistry.NULL, rank, rng, seed);
    }
}
