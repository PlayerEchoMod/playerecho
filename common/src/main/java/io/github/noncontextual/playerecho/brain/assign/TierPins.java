package io.github.noncontextual.playerecho.brain.assign;

import com.google.gson.JsonElement;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;

import java.util.LinkedHashMap;
import java.util.Map;

/** 把一名兵的熟练度钉在一档（陪练、独立 Bot 共用） */
public final class TierPins {
    private TierPins() {}

    /**
     * 把这名兵的熟练度钉成 tier：tier.base 与层顶 tierKeys 的每个键，各自限到 [max(阵营下限, assignMin), min(3, maxTier)]
     * （同 TierChain 的区间；下限高于上限取上限）。写进 UnitSpec.habits，BotUnit 构造里抽签之后立刻覆盖
     */
    public static Map<String, Double> tierHabits(String profile, int tier) {
        return tierHabits(ContentRegistry.NULL, null, profile, tier);
    }

    /** 同上，按 阵营 / 时期 / 兵种档案（独立 Bot 的人物与别的阵营兵种，BOT1213） */
    public static Map<String, Double> tierHabits(String faction, String era, String profile, int tier) {
        return pinned(ContentRegistry.get().unit(faction, profile, era), tier, k -> 0);
    }

    /**
     * 玩家的熟练度钉了基础档（design/player_layer_1213.md §4a）：tier.base = tier，每个键 = tier + 修正（TierDistribution.add：
     * 各层 tier.&lt;键&gt;.add 与 tierAll），限到同一区间；档 3 另钉 bestBot 习惯，同 benchHabits
     */
    public static Map<String, Double> playerHabits(String faction, String era, String profile, int tier) {
        return playerHabits(ContentRegistry.get().unit(faction, profile, era), tier);
    }

    public static Map<String, Double> playerHabits(ResolvedProfile rp, int tier) {
        return playerHabits(rp, tier, k -> TierDistribution.add(rp, k));
    }

    /** 同上，修正由调用方给（自建熟练度的 all + skills，design/player_layer_1213.md §2c）；技能键与上下限仍按 rp */
    public static Map<String, Double> playerHabits(ResolvedProfile rp, double tier, java.util.function.ToDoubleFunction<String> add) {
        Map<String, Double> out = pinned(rp, tier, add);
        if (tier >= 3) out.putAll(HabitDraw.bestBotPins(rp));
        return out;
    }

    private static Map<String, Double> pinned(ResolvedProfile rp, double tier, java.util.function.ToDoubleFunction<String> add) {
        ContentRegistry reg = ContentRegistry.get();
        Map<String, Double> out = new LinkedHashMap<>();
        JsonElement keys = rp.top("tierKeys");
        if (keys == null || !keys.isJsonArray()) return out;
        var spec = TierDistribution.skillSpec(reg);
        int floor = TierDistribution.floor(rp);
        out.put("tier.base", tier);
        for (JsonElement e : keys.getAsJsonArray()) {
            String k = e.getAsString();
            int[] sm = spec.apply(k);
            int lo = Math.max(floor, sm[2]), hi = Math.min(3, sm[1]);
            double want = tier + add.applyAsDouble(k);
            double t = lo > hi ? hi : Math.max(lo, Math.min(hi, want));
            out.put("tier." + k, t);
        }
        return out;
    }
}
