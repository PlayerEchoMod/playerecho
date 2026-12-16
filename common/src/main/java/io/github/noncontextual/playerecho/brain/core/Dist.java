package io.github.noncontextual.playerecho.brain.core;


/** 档位表、档案里的参数分布（docs/SKILLS.md §10.2 分布写法、§8.6） */
public sealed interface Dist {
    double sample(Rng rng);

    /** 档表以外合成的分布（浮点档在两档之间的混合，TierLerp） */
    non-sealed interface Custom extends Dist {}

    record Fixed(double v) implements Dist {
        public double sample(Rng rng) {
            return v;
        }
    }

    /** integer = true 时在 [lo, hi] 闭区间取整数 */
    record Uniform(double lo, double hi, boolean integer) implements Dist {
        public double sample(Rng rng) {
            if (integer) return lo + rng.nextInt((int) (hi - lo) + 1);
            return lo + rng.nextDouble() * (hi - lo);
        }
    }

    record Normal(double mu, double sd, boolean integer) implements Dist {
        public double sample(Rng rng) {
            double x = mu + sd * rng.nextGaussian();
            return integer ? Math.round(x) : x;
        }
    }

    /** 高斯 + 指数尾，截断到 [lo, hi]；integer = true 时先四舍五入再截断（离散 ex-Gaussian） */
    record ExGaussian(double mu, double sigma, double tau, double lo, double hi, boolean integer) implements Dist {
        public ExGaussian(double mu, double sigma, double tau, double lo, double hi) {
            this(mu, sigma, tau, lo, hi, false);
        }

        public double sample(Rng rng) {
            double x = mu + sigma * rng.nextGaussian() - tau * Math.log(1 - rng.nextDouble());
            if (integer) x = Math.round(x);
            return Math.max(lo, Math.min(hi, x));
        }
    }

    /** 离散经验分布：values[i] 出现的相对次数为 counts[i] */
    record Empirical(double[] values, double[] counts) implements Dist {
        public Empirical {
            if (values.length != counts.length || values.length == 0) throw new IllegalArgumentException("empirical");
        }

        public double sample(Rng rng) {
            double total = 0;
            for (double c : counts) total += c;
            double r = rng.nextDouble() * total;
            for (int i = 0; i < values.length; i++) {
                r -= counts[i];
                if (r < 0) return values[i];
            }
            return values[values.length - 1];
        }
    }

    /** 1 = 发生，0 = 不发生 */
    record Bernoulli(double p) implements Dist {
        public double sample(Rng rng) {
            return rng.nextDouble() < p ? 1 : 0;
        }
    }

    record Beta(double a, double b) implements Dist {
        public Beta {
            if (!(a > 0 && b > 0 && Double.isFinite(a) && Double.isFinite(b))) throw new IllegalArgumentException("beta: a, b must be finite and > 0");
        }

        /** 两个 Gamma 在对数空间里比：形状很小时 Gamma 抽值会下溢成 0，0/0 = NaN */
        public double sample(Rng rng) {
            double la = logGamma(a, rng), d = logGamma(b, rng) - la;
            // 两边都下溢到 −∞（极小形状又抽到 U = 0）时分不出大小
            if (Double.isNaN(d)) return 0.5;
            return 1 / (1 + Math.exp(d));
        }
    }

    /** 以概率 p0 为 0，否则 Beta(a, b) */
    record ZeroInflatedBeta(double p0, double a, double b) implements Dist {
        public double sample(Rng rng) {
            if (rng.nextDouble() < p0) return 0;
            return new Beta(a, b).sample(rng);
        }
    }

    /** 以 p0 的概率为 0，否则从 inner 抽（compose 的"一部分兵根本不做"，AC-COMP-3 / 4） */
    record ZeroInflated(double p0, Dist inner) implements Dist {
        public double sample(Rng rng) {
            if (rng.nextDouble() < p0) return 0;
            return inner.sample(rng);
        }
    }

    /** exp(N(ln median, sigma)) */
    record LogNormal(double median, double sigma) implements Dist {
        public double sample(Rng rng) {
            return median * Math.exp(sigma * rng.nextGaussian());
        }
    }

    /** 分桶 PMF：按 weights 选桶，桶内 [lo, hi] 均匀取整数 */
    record BucketPmf(int[] lo, int[] hi, double[] weights) implements Dist {
        public BucketPmf {
            if (lo.length != hi.length || lo.length != weights.length || lo.length == 0) throw new IllegalArgumentException("bucketPmf");
        }

        public double sample(Rng rng) {
            double total = 0;
            for (double w : weights) total += w;
            double r = rng.nextDouble() * total;
            int i = 0;
            while (i < weights.length - 1 && (r -= weights[i]) >= 0) i++;
            return lo[i] + rng.nextInt(hi[i] - lo[i] + 1);
        }
    }

    /**
     * 分位点之间分段线性的分位函数（docs/design/tier_table_mapping.md §6 #1）：p 严格递增、p[0] = 0、p[末] = 1，q 不减；
     * 按 U(0, 1) 反查；integer = true 时四舍五入
     */
    record Quantiles(double[] p, double[] q, boolean integer) implements Dist {
        public Quantiles {
            if (p.length < 2 || p.length != q.length || p[0] != 0 || p[p.length - 1] != 1) throw new IllegalArgumentException("quantiles: knots must span p 0..1");
            for (int i = 1; i < p.length; i++)
                if (!(p[i] > p[i - 1]) || q[i] < q[i - 1]) throw new IllegalArgumentException("quantiles: p must increase and q must not decrease");
        }

        public double at(double u) {
            int i = 1;
            while (i < p.length - 1 && u > p[i]) i++;
            double x = q[i - 1] + (u - p[i - 1]) / (p[i] - p[i - 1]) * (q[i] - q[i - 1]);
            return integer ? Math.round(x) : x;
        }

        public double sample(Rng rng) {
            return at(rng.nextDouble());
        }
    }

    /** inner 的抽值截断到 [lo, hi]（JSON 里 normal / lognormal 写了 lo / hi 时） */
    record Clamped(Dist inner, double lo, double hi) implements Dist {
        public double sample(Rng rng) {
            return Math.max(lo, Math.min(hi, inner.sample(rng)));
        }
    }

    /** ln 后的 Gamma(shape) 抽值；shape < 1 时用 Gamma(shape + 1) · U^(1/shape) */
    private static double logGamma(double shape, Rng rng) {
        if (shape < 1) return logGamma(shape + 1, rng) + Math.log(rng.nextDouble()) / shape;
        return Math.log(gamma(shape, rng));
    }

    /** Marsaglia–Tsang，shape ≥ 1 */
    private static double gamma(double shape, Rng rng) {
        double d = shape - 1.0 / 3, c = 1 / Math.sqrt(9 * d);
        while (true) {
            double x = rng.nextGaussian(), v = 1 + c * x;
            if (v <= 0) continue;
            v = v * v * v;
            double u = rng.nextDouble();
            if (u < 1 - 0.0331 * x * x * x * x || Math.log(u) < 0.5 * x * x + d * (1 - v + Math.log(v))) return d * v;
        }
    }
}
