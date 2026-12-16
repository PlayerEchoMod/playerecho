package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 情境内选择器（docs/SKILLS.md §6.4），每兵一份。只在决策点调用。选招三步（docs/design/param_layers.md §4.1，作者 10-30，0.8.3 第 6 步）：
 * ①门控、适合度 &gt; 0（只当门，不乘进概率）、权重 &gt; 0 → ②只留整数档最高的一档（k &gt; 0 时次一档按 w × k）→ ③同档按权重抽签。
 * 刚失败过的候选按失败记忆的重试把握：把握低于代价不进门，进门后权重乘把握（backoff_audit_1207 §6.7 a8）。
 * 同档里权重 0.036 的"会但不爱用"仍按比例出现 [T1][U2]；第 1 步后空集返回 null（这一 tick 不出手，下个决策点重选，§4.4）。
 */
public final class Selector {
    public enum Renorm { FLAT, NESTED }

    /** cutFrac 0.8.3 起不用（适合度只当门，param_layers §4.1）；k = 松紧系数（§4.3，作者 Q8 默认 0） */
    public record Params(double cutFrac, double commitment, int failCooldown, Renorm renorm, double k) {
        public Params(double cutFrac, double commitment, int failCooldown, Renorm renorm) {
            this(cutFrac, commitment, failCooldown, renorm, 0);
        }
    }

    /**
     * @param key      skill:purpose，与 prefs 键一致
     * @param group    prefs.groups 里所属的组，无则 null
     * @param ready    Skill.ready()：背包 + 档位 + 机制前置
     * @param weight   prefs 解析出的权重，缺键 = 0
     * @param comboUse 前一技能 SUCCESS 且在连招窗口内时的 combo.use，否则 0
     */
    /** tier = 选项的整数档（param_layers §4.2：min(maxTier, 关键原子整数档的最低值)） */
    public record Candidate(String key, String group, boolean ready, double suitability, double weight, double comboUse, int tier) {
        public Candidate(String key, String group, boolean ready, double suitability, double weight, double comboUse) {
            this(key, group, ready, suitability, weight, comboUse, 0);
        }

        public static Candidate of(String key, boolean ready, double suitability, double weight) {
            return new Candidate(key, null, ready, suitability, weight, 0, 0);
        }

        public static Candidate of(String key, boolean ready, double suitability, double weight, int tier) {
            return new Candidate(key, null, ready, suitability, weight, 0, tier);
        }
    }

    public record Row(String key, boolean gate, double suitability, double weight, double p) {}

    /** 一次抽签的记录，供权重反推（§12.3 第 9 条） */
    public record Trace(long tick, List<Row> rows, String chosen) {}

    /**
     * 失败记忆接入（backoff_audit_1207 §6.7 a8）：fails = 兵的统一失败记忆（null = 用本实例自带的一份，单测）；premise = 按技能键给这一刻的前提签名；
     * cost = 按技能键给尝试代价 ÷ 成功价值（AtomFailMemory.cost）
     */
    public record Retry(AtomFailMemory fails, java.util.function.ToLongFunction<String> premise, java.util.function.ToDoubleFunction<String> cost) {}

    private final AtomFailMemory own = new AtomFailMemory();
    private Retry retry = new Retry(null, k -> 0, k -> AtomFailMemory.RETRY_COST);
    private Trace last;

    /** 这一 tick 的失败记忆接入；之后的 failed / cooling / select 都按它 */
    public Selector bind(Retry r) {
        retry = r;
        return this;
    }

    private AtomFailMemory mem() {
        return retry.fails() == null ? own : retry.fails();
    }

    /** 技能 FAILURE（§6.7 a8，原 [X5] 门控 cooldown tick）：按这一刻的前提记一次失败，half = 半衰期；half ≤ 0 = 不记（同 tick 可重开，AC-C6-9） */
    public void failed(String key, long tick, int half) {
        if (half <= 0) return;
        mem().record(AtomFailMemory.Kind.SKILL, AtomFailMemory.key(key), retry.premise().applyAsLong(key), (int) tick, half);
    }

    /** 前提没变、重试把握还低于 cost */
    public boolean cooling(String key, long tick) {
        return odds(key, tick) < retry.cost().applyAsDouble(key);
    }

    /** 重试把握（§6.1）：没失败过 / 前提变了 = 1 */
    public double odds(String key, long tick) {
        return mem().odds(AtomFailMemory.Kind.SKILL, AtomFailMemory.key(key), retry.premise().applyAsLong(key), (int) tick);
    }

    /**
     * @param committed 仅在情境切换（E2）时传入：正在运行且可让出的技能 key，其权重乘 1 + commitment [T6]
     * @return 选中的候选；全被门控或剔除时为 null（调用方走 lowFallback）
     */
    public Candidate select(long tick, List<Candidate> cands, Params params, String committed, Rng rng) {
        int n = cands.size();
        boolean[] gate = new boolean[n];
        boolean[] alive = new boolean[n];
        double[] w = new double[n];
        int top = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) {
            Candidate c = cands.get(i);
            double odds = odds(c.key(), tick);
            gate[i] = c.ready() && odds >= retry.cost().applyAsDouble(c.key());
            w[i] = c.weight() * (1 + c.comboUse()) * (c.key().equals(committed) ? 1 + params.commitment() : 1) * odds;
            alive[i] = gate[i] && c.suitability() > 0 && w[i] > 0;
            if (alive[i]) top = Math.max(top, c.tier());
        }
        for (int i = 0; i < n; i++) {
            if (!alive[i]) continue;
            double f = TierPick.factor(cands.get(i).tier(), top, params.k());
            if (f <= 0) alive[i] = false;
            else if (f != 1) w[i] *= f;
        }

        double[] p = params.renorm() == Renorm.NESTED ? nested(cands, alive, w) : flat(alive, w);

        int chosen = -1;
        double r = rng.nextDouble();
        for (int i = 0; i < n; i++) {
            if (!alive[i]) continue;
            chosen = i;
            r -= p[i];
            if (r < 0) break;
        }

        List<Row> rows = new ArrayList<>(n);
        for (int i = 0; i < n; i++) rows.add(new Row(cands.get(i).key(), gate[i], cands.get(i).suitability(), w[i], p[i]));
        last = new Trace(tick, rows, chosen < 0 ? null : cands.get(chosen).key());
        return chosen < 0 ? null : cands.get(chosen);
    }

    /** 在剩下的候选里按权重归一；全为 0 时均匀（档案没写 = 没有偏好） */
    private static double[] flat(boolean[] alive, double[] w) {
        double[] p = new double[w.length];
        double sum = 0;
        int count = 0;
        for (int i = 0; i < w.length; i++) if (alive[i]) { sum += w[i]; count++; }
        for (int i = 0; i < w.length; i++) if (alive[i]) p[i] = sum > 0 ? w[i] / sum : 1.0 / count;
        return p;
    }

    /**
     * 组份额 = 组内全部成员（含被门控掉的）的权重和，先在组内归一、再在组与单项之间归一：
     * 缺珍珠时它的份额优先转给同组的风弹，而不是摊给所有候选（§14 第 6 条）。
     */
    private static double[] nested(List<Candidate> cands, boolean[] alive, double[] w) {
        int n = w.length;
        Map<String, Double> share = new HashMap<>();
        Map<String, Double> aliveSum = new HashMap<>();
        Map<String, Integer> aliveCount = new HashMap<>();
        for (int i = 0; i < n; i++) {
            String g = cands.get(i).group();
            if (g == null) continue;
            share.merge(g, w[i], Double::sum);
            if (alive[i]) {
                aliveSum.merge(g, w[i], Double::sum);
                aliveCount.merge(g, 1, Integer::sum);
            }
        }
        double total = 0;
        for (int i = 0; i < n; i++) if (alive[i] && cands.get(i).group() == null) total += w[i];
        for (Map.Entry<String, Integer> e : aliveCount.entrySet()) total += share.get(e.getKey());
        if (total <= 0) return flat(alive, w);

        double[] p = new double[n];
        for (int i = 0; i < n; i++) {
            if (!alive[i]) continue;
            String g = cands.get(i).group();
            if (g == null) {
                p[i] = w[i] / total;
            } else {
                double inner = aliveSum.get(g) > 0 ? w[i] / aliveSum.get(g) : 1.0 / aliveCount.get(g);
                p[i] = share.get(g) / total * inner;
            }
        }
        return p;
    }

    public Trace lastTrace() {
        return last;
    }
}
