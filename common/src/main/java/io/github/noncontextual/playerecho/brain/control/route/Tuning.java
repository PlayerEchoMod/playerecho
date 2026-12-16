package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import com.google.gson.JsonObject;

import java.util.EnumMap;

/**
 * 选路打分的参数（skills/routeScore.json 一处）。M1 RouteParams 落地前的适配层：打分与手段只经 Tuning.get() 读，落地后把来源换成 RouteParams.get()。
 * 用时常量只给 Primitives 读（M6）；物理常数（疾跑、跳上、珍珠弹道）直接读 Moves / Ballistics，不在这里复制。
 */
public record Tuning(EnumMap<MeansFamily, Double> family, int kPerFamily, EnumMap<MeansKind, double[]> pFail, EnumMap<MeansKind, Double> loss,
                     double keepPearl, double keepHpSlope, double keepFollow, JsonObject means) {
    private static final io.github.noncontextual.playerecho.brain.data.PerRegistry<Tuning> CURRENT =
            new io.github.noncontextual.playerecho.brain.data.PerRegistry<>(r -> fromJson(r.skill("routeScore").json));

    public static Tuning get() {
        return CURRENT.get();
    }

    public static Tuning fromJson(JsonObject j) {
        EnumMap<MeansFamily, Double> fam = new EnumMap<>(MeansFamily.class);
        for (MeansFamily f : MeansFamily.values()) fam.put(f, j.getAsJsonObject("family").get(f.name()).getAsDouble());
        EnumMap<MeansKind, double[]> p = new EnumMap<>(MeansKind.class);
        EnumMap<MeansKind, Double> loss = new EnumMap<>(MeansKind.class);
        for (var e : j.getAsJsonObject("risk").entrySet()) {
            if (!e.getValue().isJsonObject()) continue;
            MeansKind k = MeansKind.valueOf(e.getKey());
            var arr = e.getValue().getAsJsonObject().getAsJsonArray("pFail");
            double[] v = new double[arr.size()];
            for (int i = 0; i < v.length; i++) v[i] = arr.get(i).getAsDouble();
            p.put(k, v);
            loss.put(k, e.getValue().getAsJsonObject().get("lossTicks").getAsDouble());
        }
        JsonObject keep = j.getAsJsonObject("keep");
        return new Tuning(fam, j.get("kPerFamily").getAsInt(), p, loss, keep.get("pearl").getAsDouble(), keep.get("hpSlope").getAsDouble(),
                keep.get("follow").getAsDouble(), j.getAsJsonObject("means"));
    }

    /** 估值常量（means 段） */
    public double m(String key) {
        return means.get(key).getAsDouble();
    }

    /** 档并入用时（作者 11-20，§9.5）：档低用时长；档 3 = 1 */
    public double timeFactor(double tier) {
        return 1 + m("tierTime") * (3 - clamp(tier));
    }

    /** P(失手 | 手段, 档)，浮点档线性插值；表里没有的手段为 0 */
    public double pFail(MeansKind k, double tier) {
        double[] v = pFail.get(k);
        if (v == null) return 0;
        double x = Math.max(0, Math.min(v.length - 1, tier));
        int a = (int) Math.floor(x), b = Math.min(v.length - 1, a + 1);
        return v[a] + (x - a) * (v[b] - v[a]);
    }

    /** 物理风险 = P(失手 | 手段, 档) × 损失（tick）× 次数 */
    public double risk(MeansKind k, double tier, double times) {
        return pFail(k, tier) * loss.getOrDefault(k, 0.0) * times;
    }

    /**
     * 珍珠「留作脱身」的机会代价，扔 pearls 颗（design/pearl_cost_1210.md）：每颗 = keep.pearl（tick / 价值单位）× 这颗的边际价值
     * （ItemValue.marginal，脱身 / 拾取 / 补给同一条曲线；第 i 颗按扔后剩 n − 1 − i 颗）× 用途系数（{@link #weight}）× 血越少越贵
     */
    public double keep(RouteContext c, int pearls) {
        double hpFrac = c.maxHp <= 0 ? 1 : Math.max(0, Math.min(1, c.hp / c.maxHp));
        double each = keepPearl * weight(c) * (1 + keepHpSlope * (1 - hpFrac));
        if (each == 0) return 0;
        int n = c.stock.n(Stock.Item.PEARL);
        double sum = 0;
        for (int i = 0; i < pearls; i++) sum += each * ItemValue.marginal(ItemIds.PEARL, n - 1 - i);
        return sum;
    }

    /** 珍珠的用途系数：跟首领 / 追敌取这名兵抽的 route.keepFollow / route.keepChase，没抽到跟首领用 keep.follow、其余用 RouteParams.keepWeight；脱身 0 */
    public double weight(RouteContext c) {
        double own = switch (c.situation) {
            case FOLLOW -> c.keepFollow;
            case CHASE -> c.keepChase;
            default -> Double.NaN;
        };
        if (Double.isFinite(own) && own >= 0) return own;
        return c.situation == Situation.FOLLOW ? keepFollow : RouteParams.keepWeight(c.situation);
    }

    private static double clamp(double t) {
        return Math.max(0, Math.min(3, t));
    }
}
