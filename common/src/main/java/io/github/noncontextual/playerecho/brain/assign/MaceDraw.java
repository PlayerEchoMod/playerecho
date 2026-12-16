package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.BetaFn;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.TreeMap;

/**
 * 锤兵的每兵抽取（docs/MACE.md §6.1、§7）：习惯树有 mace.draw 时，
 * <ul>
 * <li>空战原子的档 0.8.3 起走统一继承链（TierChain：兵种层 add +2，param_layers §5.1），这里不再另抽底子；</li>
 * <li>mace.opener：偏好表 prefs.maceOpener 的中心（全局 × 阵营 / 兵种 mul，指挥官 ground × 0.2 = 作者 Q6）× 每兵对数正态倍数 LogNormal(1, prefsSigma × habitSpread)，
 * 再归一成份额（I18：0.8.3 第 6 步取代原来的 Dirichlet(conc × alpha)，param_layers §4.5）；</li>
 * <li>habits 里列的每个路径按它的分布抽（类别型写类别名），写进同一棵树。</li>
 * </ul>
 * 用调用方给的另一条随机流（种子 = 战斗流种子 ^ SEED），所以加这项不改变已有习惯的抽签序列；只有锤兵（指挥官、重锤手）调用。
 */
public final class MaceDraw {
    public static final long SEED = 0x4D414345L;
    /** 开局偏好每兵倍数的流盐 */
    static final long OPENER_SALT = 0x4F50454EL;

    private MaceDraw() {}

    public static HabitDraw.Result draw(HabitDraw.Result base, Rng rng) {
        return draw(base, rng, rng.nextLong());
    }

    /** seed = 兵的种子：开局偏好的每兵倍数按"maceOpener | 候选名"各自一条流（同 ChoiceDraw），与 JSON 里的书写顺序和候选个数无关 */
    public static HabitDraw.Result draw(HabitDraw.Result base, Rng rng, long seed) {
        JsonObject tree = base.profile().habitTree();
        Map<String, Double> drawn = new TreeMap<>(base.drawn());
        Map<String, String> labels = new TreeMap<>(base.labels());
        if (!apply(tree, rng, drawn, labels, Spread.of(base.profile()), base.profile().prefs("maceOpener", Map.of()), seed)) return base;
        ResolvedProfile p = base.profile().withHabits(tree);
        return new HabitDraw.Result(p, drawn, labels);
    }

    /** opener = prefs.maceOpener 解析后的中心（候选名 → 中心）；空表不写 mace.opener */
    static boolean apply(JsonObject tree, Rng rng, Map<String, Double> drawn, Map<String, String> labels, double h, Map<String, Double> opener, long seed) {
        if (!tree.has("mace") || !tree.getAsJsonObject("mace").has("draw")) return false;
        JsonObject d = tree.getAsJsonObject("mace").getAsJsonObject("draw");
        double sigma = tree.has("choiceJitter") && tree.getAsJsonObject("choiceJitter").has("prefsSigma")
                ? tree.getAsJsonObject("choiceJitter").get("prefsSigma").getAsDouble() : 0.4;
        Dist unit = new Dist.LogNormal(1, sigma * h);
        Map<String, Double> v = new java.util.LinkedHashMap<>();
        double sum = 0;
        for (Map.Entry<String, Double> e : opener.entrySet()) {
            // 每个候选一条流（第 6 步审计 #5）：不消耗本流，后面的数值习惯不随候选个数移动
            double x = e.getValue() * unit.sample(TierChain.stream(seed, OPENER_SALT, "maceOpener|" + e.getKey()));
            v.put(e.getKey(), x);
            sum += x;
        }
        JsonObject out = new JsonObject();
        for (Map.Entry<String, Double> e : v.entrySet()) {
            // 中心全为 0（阵营 / 兵种把三项都 mul 0）= 都禁用，份额全 0，不变成均匀（第 6 步审计 #2；空集由 EngageSlot 按 §4.4 处理）
            double share = sum > 0 ? e.getValue() / sum : 0;
            out.add(e.getKey(), new JsonPrimitive(share));
            drawn.put("mace.opener." + e.getKey(), share);
        }
        if (!v.isEmpty()) put(tree, "mace.opener", out);
        // 调用方的流只取一个种子，每个习惯按路径一条流（HabitDraw.stream）：加 / 删 / 重排习惯不移动别的习惯
        long s = rng.nextLong();
        for (Map.Entry<String, JsonElement> e : d.getAsJsonObject("habits").entrySet()) {
            JsonElement spec = Spread.apply(e.getValue(), h);
            Rng item = HabitDraw.stream(s, e.getKey());
            double x = spec.isJsonObject() && spec.getAsJsonObject().has("streamAs") ? remap(spec.getAsJsonObject(), item) : DistJson.parse(spec).sample(item);
            if (DistJson.isCategorical(spec)) {
                String label = DistJson.labels(spec.getAsJsonObject()).get((int) x);
                put(tree, e.getKey(), new JsonPrimitive(label));
                labels.put(e.getKey(), label);
            } else {
                put(tree, e.getKey(), new JsonPrimitive(x));
            }
            drawn.put(e.getKey(), x);
        }
        // I8（代定条目 #13，作者 10-28 物品规则）：地面武器缺货时去掉缺货的、剩下的按同一分布归一。每兵抽一个 u（自己一条流 mace.groundWeaponU），
        // 缺货时在剩下的类别上按 u 反查累积份额，所以同一兵同一缺货组合总选同一样，兵与兵之间按归一后的份额分布（MaceKit.groundWeapon）
        JsonElement gw = d.getAsJsonObject("habits").get("mace.groundWeapon");
        if (gw != null && DistJson.isCategorical(gw)) {
            double u = HabitDraw.stream(s, "mace.groundWeaponU").nextDouble();
            put(tree, "mace.groundWeaponU", new JsonPrimitive(u));
            drawn.put("mace.groundWeaponU", u);
            for (Map.Entry<String, JsonElement> e : gw.getAsJsonObject().getAsJsonObject("p").entrySet())
                put(tree, "mace.groundWeaponP." + e.getKey(), new JsonPrimitive(e.getValue().getAsDouble()));
        }
        return true;
    }

    /**
     * 改了参数的已有项（AC-PA-2）：按 streamAs 里的旧 Beta 抽（随机流的消耗与改前相同，后面各项的抽值不变），再按分位映射到新 Beta。
     * 只支持 Beta → Beta
     */
    static double remap(JsonObject spec, Rng rng) {
        JsonObject old = spec.getAsJsonObject("streamAs");
        if (!"beta".equals(old.get("dist").getAsString()) || !"beta".equals(spec.get("dist").getAsString()))
            throw new IllegalArgumentException("streamAs supports beta -> beta only: " + spec);
        double x = DistJson.parse(old).sample(rng);
        double u = BetaFn.cdf(x, old.get("a").getAsDouble(), old.get("b").getAsDouble());
        return BetaFn.quantile(u, spec.get("a").getAsDouble(), spec.get("b").getAsDouble());
    }

    /** 点分路径写进树，缺的父节点补上；父节点是 {value, …} 叶子时整个换掉 */
    static void put(JsonObject tree, String path, JsonElement v) {
        String[] seg = path.split("\\.");
        JsonObject cur = tree;
        for (int i = 0; i < seg.length - 1; i++) {
            JsonElement next = cur.get(seg[i]);
            if (next == null || !next.isJsonObject() || next.getAsJsonObject().has("value")) {
                JsonObject o = new JsonObject();
                cur.add(seg[i], o);
                cur = o;
            } else {
                cur = next.getAsJsonObject();
            }
        }
        cur.add(seg[seg.length - 1], v);
    }
}
