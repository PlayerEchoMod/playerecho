package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;

/**
 * 浮点档位的插值（docs/design/float_skill_design.md §2，AC-FSK-2）：tier.&lt;id&gt; = 整数档 + 档内小数 u，参数在档 floor(x) 与 floor(x) + 1
 * 之间按 u 插。门控（会哪些做法、null = 不会、method）一律取整数档；x 为整数、高档为 null 或缺键时返回低档原值，不消耗随机数。
 */
public final class TierLerp {
    private static final java.util.Map<String, String> PATHS = new java.util.concurrent.ConcurrentHashMap<>();

    private TierLerp() {}

    /** x 档的参数：u = 0 或高档没有这一档 / 不会时返回低档同一对象 */
    public static ProfParams at(TierTable t, double x) {
        if (!(x >= 0)) return t.at((int) x);
        int t0 = (int) Math.floor(x);
        double u = x - t0;
        ProfParams lo = t.at(t0);
        if (u <= 0 || lo == null) return lo;
        ProfParams hi = t.at(t0 + 1);
        return hi == null ? lo : new Lerped(lo, hi, u);
    }

    /** 读本兵的 tier.&lt;atom&gt;（截到 [0, maxTier]，没有取 fallback）再插值 */
    public static ProfParams of(TierTable t, HabitView h, String atom, double fallback, int maxTier) {
        return at(t, x(h, atom, fallback, maxTier));
    }

    /** 本兵在 atom 上的浮点档，截到 [0, maxTier] */
    public static double x(HabitView h, String atom, double fallback, int maxTier) {
        return Math.max(0, Math.min(maxTier, h.num(PATHS.computeIfAbsent(atom, "tier."::concat), fallback)));
    }

    /** 纯数组锚点（熟练度系数、失误率）：anchors[i] = 档 i 的值，x 超出两端取端点 */
    public static double num(double[] anchors, double x) {
        if (!(x > 0)) return anchors[0];
        if (x >= anchors.length - 1) return anchors[anchors.length - 1];
        int t0 = (int) Math.floor(x);
        double u = x - t0;
        return u <= 0 ? anchors[t0] : anchors[t0] + u * (anchors[t0 + 1] - anchors[t0]);
    }

    /** 档位显示（dev human）：整数档写整数，带小数的写两位小数 */
    public static String text(double x) {
        return x == Math.floor(x) ? String.valueOf((int) x) : String.format(java.util.Locale.ROOT, "%.2f", x);
    }

    static double lerp(double a, double b, double u) {
        return a + u * (b - a);
    }

    /** 两档之间的参数：数值线性插值；同族分布插参数；其他分布按 u 混合（每次抽样先掷一次 u′ &lt; u 取高档） */
    record Lerped(ProfParams lo, ProfParams hi, double u) implements ProfParams {
        @Override
        public int tier() {
            return lo.tier();
        }

        @Override
        public String method() {
            return lo.method();
        }

        @Override
        public double num(String key, double fallback) {
            double a = lo.num(key, Double.NaN);
            if (Double.isNaN(a)) return fallback;
            double b = hi.num(key, Double.NaN);
            return Double.isNaN(b) ? a : lerp(a, b, u);
        }

        @Override
        public Dist dist(String key) {
            Dist a = lo.dist(key), b;
            try {
                b = hi.dist(key);
            } catch (IllegalArgumentException e) {
                return a;
            }
            return mix(a, b, u);
        }
    }

    /**
     * 两个分布按 u 合成。fixed 与 uniform / normal / bernoulli 之间按退化分布算同族（档 3 完美体多为 fixed，整数时机朝它连续收窄，
     * AI 助手代定）；uniform 的整数上下界插值后各自四舍五入
     */
    static Dist mix(Dist a, Dist b, double u) {
        if (a instanceof Dist.Fixed fa && b instanceof Dist.Fixed fb) return new Dist.Fixed(lerp(fa.v(), fb.v(), u));
        if (a instanceof Dist.Uniform ua && b instanceof Dist.Fixed fb) b = new Dist.Uniform(fb.v(), fb.v(), ua.integer());
        if (a instanceof Dist.Fixed fa && b instanceof Dist.Uniform ub) a = new Dist.Uniform(fa.v(), fa.v(), ub.integer());
        if (a instanceof Dist.Uniform ua && b instanceof Dist.Uniform ub && ua.integer() == ub.integer()) {
            double lo = lerp(ua.lo(), ub.lo(), u), hi = lerp(ua.hi(), ub.hi(), u);
            if (ua.integer()) {
                lo = Math.round(lo);
                hi = Math.max(lo, Math.round(hi));
            }
            return new Dist.Uniform(lo, hi, ua.integer());
        }
        if (a instanceof Dist.Normal na && b instanceof Dist.Fixed fb) b = new Dist.Normal(fb.v(), 0, na.integer());
        if (a instanceof Dist.Fixed fa && b instanceof Dist.Normal nb) a = new Dist.Normal(fa.v(), 0, nb.integer());
        if (a instanceof Dist.Normal na && b instanceof Dist.Normal nb && na.integer() == nb.integer())
            return new Dist.Normal(lerp(na.mu(), nb.mu(), u), lerp(na.sd(), nb.sd(), u), na.integer());
        if (a instanceof Dist.Bernoulli && b instanceof Dist.Fixed fb && fb.v() >= 0 && fb.v() <= 1) b = new Dist.Bernoulli(fb.v());
        if (a instanceof Dist.Fixed fa && b instanceof Dist.Bernoulli && fa.v() >= 0 && fa.v() <= 1) a = new Dist.Bernoulli(fa.v());
        if (a instanceof Dist.Bernoulli ba && b instanceof Dist.Bernoulli bb) return new Dist.Bernoulli(lerp(ba.p(), bb.p(), u));
        if (a instanceof Dist.ExGaussian ea && b instanceof Dist.ExGaussian eb && ea.lo() == eb.lo() && ea.hi() == eb.hi() && ea.integer() == eb.integer())
            return new Dist.ExGaussian(lerp(ea.mu(), eb.mu(), u), lerp(ea.sigma(), eb.sigma(), u), lerp(ea.tau(), eb.tau(), u), ea.lo(), ea.hi(), ea.integer());
        // 分位族（tier_table_mapping §6 #3，AI 助手代定）：两端都是 quantiles（fixed 视为退化分位函数）时插分位函数 Q_x(p) = Q_lo(p) + u (Q_hi(p) − Q_lo(p))，
        // 中位按锚点线性插；分位点不一致时取两边分位点的并集
        if (a instanceof Dist.Quantiles qa && b instanceof Dist.Fixed fb) b = new Dist.Quantiles(qa.p(), constant(qa.p().length, fb.v()), qa.integer());
        if (a instanceof Dist.Fixed fa && b instanceof Dist.Quantiles qb) a = new Dist.Quantiles(qb.p(), constant(qb.p().length, fa.v()), qb.integer());
        if (a instanceof Dist.Quantiles qa && b instanceof Dist.Quantiles qb && qa.integer() == qb.integer()) {
            java.util.TreeSet<Double> ps = new java.util.TreeSet<>();
            for (double p : qa.p()) ps.add(p);
            for (double p : qb.p()) ps.add(p);
            double[] p = new double[ps.size()], q = new double[ps.size()];
            Dist.Quantiles ra = new Dist.Quantiles(qa.p(), qa.q(), false), rb = new Dist.Quantiles(qb.p(), qb.q(), false);
            int i = 0;
            for (double x : ps) {
                p[i] = x;
                q[i++] = lerp(ra.at(x), rb.at(x), u);
            }
            return new Dist.Quantiles(p, q, qa.integer());
        }
        if (a instanceof Dist.LogNormal la && b instanceof Dist.LogNormal lb)
            return new Dist.LogNormal(lerp(la.median(), lb.median(), u), lerp(la.sigma(), lb.sigma(), u));
        return new Mix(a, b, u);
    }

    private static double[] constant(int n, double v) {
        double[] out = new double[n];
        java.util.Arrays.fill(out, v);
        return out;
    }

    /** 不同族：每次抽样用同一个 Rng 先掷 u′，u′ &lt; u 取高档（只在 x 带小数时出现，整数档不经过这里） */
    record Mix(Dist lo, Dist hi, double u) implements Dist.Custom {
        @Override
        public double sample(Rng rng) {
            return rng.nextDouble() < u ? hi.sample(rng) : lo.sample(rng);
        }
    }
}
