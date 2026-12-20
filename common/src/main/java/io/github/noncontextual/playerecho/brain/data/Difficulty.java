package io.github.noncontextual.playerecho.brain.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Map;

/**
 * 难度预设（design/ux_package_design.md §1，0.8.0 part 9）：只改档位抽取的底子金字塔 tier.draw.pyramid，不碰 jitter / tierShift / maxTier。
 * 对每个档案按 p' = p ⊙ w（w = 预设金字塔 / 老兵金字塔）平移，HabitDraw.pick 按权重和抽，不必再归一。老兵 = 恒等（返回同一个对象），
 * 老存档逐兵不变。任何预设都没有档 0 的键（NULL 不出档 0）。档 3 = 完美体。数值 AI 助手代定。
 */
public final class Difficulty {
    public enum Preset {
        RECRUIT("recruit", "新兵", 0.85, 0.15, 0.00),
        VETERAN("veteran", "老兵", 0.55, 0.35, 0.10),
        ELITE("elite", "精锐", 0.25, 0.50, 0.25),
        ACE("ace", "王牌", 0.00, 0.30, 0.70),
        /** 全员完全体（G7）：底子全档 3，且原子不抖动、各取允许的最高档（TierChain） */
        PERFECT("perfect", "完全体", 0.00, 0.00, 1.00),
        /** 全员 T0（测试中，brain/data/Perfect）：写死等级的熟练度也算，只有单独指定了等级的 Bot 不算（Proficiencies.base） */
        HACKER("hacker", "黑客", 0.00, 0.00, 1.00);

        public final String id, label;
        /** 档 1 / 2 / 3 的概率 */
        public final double[] p;

        Preset(String id, String label, double t1, double t2, double t3) {
            this.id = id;
            this.label = label;
            this.p = new double[]{t1, t2, t3};
        }

        public static Preset of(String id) {
            for (Preset x : values()) if (x.id.equals(id)) return x;
            return null;
        }
    }

    public static final Preset DEFAULT = Preset.VETERAN;
    private static volatile Preset current = DEFAULT;

    private Difficulty() {}

    public static Preset current() {
        return current;
    }

    /** 服务端读档 / 改设置时调；只影响之后生成的兵 */
    public static void set(Preset p) {
        current = p == null ? DEFAULT : p;
    }

    /** 档 t（1..3）的平移权重 w = 预设 / 老兵 */
    public static double weight(Preset p, int t) {
        if (t < 1 || t > 3) return 1;
        return p.p[t - 1] / DEFAULT.p[t - 1];
    }

    /** HabitDraw 用：按当前预设平移金字塔；老兵返回原对象（逐位不变） */
    public static JsonObject apply(JsonObject pyramid) {
        return apply(pyramid, current);
    }

    public static JsonObject apply(JsonObject pyramid, Preset p) {
        if (p == DEFAULT || pyramid == null) return pyramid;
        JsonObject o = new JsonObject();
        double sum = 0;
        for (Map.Entry<String, JsonElement> e : pyramid.entrySet()) {
            int t = Integer.parseInt(e.getKey());
            double w = e.getValue().getAsDouble() * weight(p, t);
            sum += w;
            o.addProperty(e.getKey(), w);
        }
        // 平移后全为 0（只有一个档的金字塔，如锤兵 {3: 1} 在新兵下）：保留原金字塔——那张表定的是"这一类兵就是这个档"，预设不改它
        return sum > 0 ? o : pyramid;
    }

    /** 有效金字塔（归一后，AC-UX-1.5）：arch = 档 1..3 的原型概率 */
    public static double[] effective(double[] arch, Preset p) {
        double[] r = new double[3];
        double sum = 0;
        for (int i = 0; i < 3; i++) sum += r[i] = arch[i] * weight(p, i + 1);
        for (int i = 0; i < 3; i++) r[i] = sum > 0 ? r[i] / sum : 0;
        return r;
    }
}
