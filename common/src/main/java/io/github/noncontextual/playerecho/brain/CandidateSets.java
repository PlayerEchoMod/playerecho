package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.data.HabitCentre;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;

import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;

/**
 * 主技能选择（brain_v3_target §2.5，v3_contracts §1.5；M3）：每兵一份。候选 = 声明了 serves() 的需要类技能（同一实例挂几处合成一条），
 * 熟练度 0 不进候选；权重 = 偏好 × 熟练度系数 × 标签修正。在跑的主技能有承诺时留着它。声明一律读 underlying()（MacePack.freeze 等包装不转发 v3 声明）。
 * 一个做法可进几个需要的候选集（Skill.servesNeed，M5-A）；兜底层（Skill.fallback）：只在最低的有可行候选的那一层里抽，更低层出现可行候选也算局面变了。
 * 抽签用调用方给的每兵独立随机流（{@link #stream}），不动全局流与 Rng.DRAWS 计数。
 * 打 / 避险 / 回血（{@link #byValue}）按期望血量差 {@link Skill#value} 选：偏好低的先扣使用代价（needs.json prefCost，{@link WeightedChoice#prefCost}），
 * 比最优低超过近似平手带（needs.json tieBand）的去掉，剩下的才按权重抽；偏好 0 不一票否决
 * （UESC1216，docs/design/utility_unify_1211.md「近似平手」节）。其余需要（命令、补给、闲置）没有血量口径，
 * 按权重抽，权重没变就不重抽。这里只读分数与声明，不认任何一招的名字
 */
public final class CandidateSets {
    /**
     * 一条候选：feasible 由调度方给（上一 tick 挂载门 ∧ 可行性前提 ∧ ready ∧ 开始门，只看不动），commitment 读技能自报；
     * habit = 挂载的习惯（null 用 choose 的 h）
     */
    public record Entry(Skill skill, HabitView habit, BooleanSupplier feasible, DoubleSupplier commitment, BooleanSupplier holds,
                        DoubleSupplier value) {
        public Entry(Skill skill, HabitView habit, BooleanSupplier feasible, DoubleSupplier commitment) {
            this(skill, habit, feasible, commitment, () -> false, () -> Double.NaN);
        }

        /** 进需要 n 的候选集吗（一个做法可服务几个需要，M5-A） */
        public boolean serves(Need n) {
            return skill.underlying().servesNeed(n);
        }
    }

    private final List<Entry> entries;
    /** 上一次 choose 的需要与各候选权重（下标同 entries，不属该需要的为 0）：没变就不重抽 */
    private Need lastNeed;
    private final double[] lastW;
    private final boolean[] drawSet;
    private final int[][] byNeed = new int[Need.values().length][];
    private final HabitCentre[] reference;
    private HabitView lastHabit;
    private HabitCentre fallback;
    /** 上一次 choose 有可行候选的最低兜底层（没有为 MAX_VALUE） */
    private int lastLow = Integer.MAX_VALUE;
    /** 上次抽签时中签者在最低兜底层里的权重份额（-1 = 还没抽过）与当时的可行候选；候选集合没变、份额没塌到一半以下不重抽，权重随距离连续变时不每拍换招 */
    private double drawShare = -1;
    private static final double RESHARE = 0.5;
    /** 在跑的那个留在近似平手里的带宽倍数：放宽一倍，期望值在带边上抖时不每拍进出 */
    private static final double KEEP_BAND = 2;
    private final double[] w;
    private final double[] v;
    /** 按期望值选时每项的偏好与它在人群中心的参考值（使用代价，UESC1216） */
    private final double[] pr, rf;
    private final boolean[] ok;
    private final int[] lv;

    public CandidateSets(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        w = new double[this.entries.size()];
        v = new double[this.entries.size()];
        pr = new double[this.entries.size()];
        rf = new double[this.entries.size()];
        ok = new boolean[this.entries.size()];
        lv = new int[this.entries.size()];
        lastW = new double[w.length];
        drawSet = new boolean[w.length];
        reference = new HabitCentre[w.length];
        for (int i = 0; i < w.length; i++) {
            var h = this.entries.get(i).habit();
            if (h != null) reference[i] = new HabitCentre(h);
        }
        int[] indices = new int[w.length];
        for (Need n : Need.values()) {
            int count = 0;
            for (int i = 0; i < w.length; i++) if (this.entries.get(i).serves(n)) indices[count++] = i;
            byNeed[n.ordinal()] = Arrays.copyOf(indices, count);
        }
    }

    /** 这个需要有没有声明过的候选（没有 = 该需要仍按 N2 挂载门控跑，见 Brain） */
    public boolean has(Need n) {
        return n != null && byNeed[n.ordinal()].length > 0;
    }

    /** 候选为需要 n 的权重：不进 n 的候选集为 0 */
    static double weight(Skill skill, Need n, HabitView h, long tags) {
        return skill.underlying().servesNeed(n) ? Skill.weight(skill, h, tags) : 0;
    }

    /** 按期望血量差选的需要（UTIL1211 第 3 步的口径） */
    public static boolean byValue(Need n) {
        return n == Need.FIGHT || n == Need.AVOID || n == Need.HEAL;
    }

    /**
     * 候选为需要 n 可用（fix-designs R4-7：需要层的可行性 Brain.infeasible 与抽签 choose 共用这一处判据，需要可行就一定抽得出主技能）：
     * 按期望值选的需要 = 进候选集 ∧ 档 &gt; 0 ∧ 标签没关掉 ∧ 可行（偏好不再否决）；其余 = 权重 &gt; 0 ∧ 可行。可行只在前面都过时问
     */
    public static boolean viable(Skill skill, Need n, HabitView h, long tags, BooleanSupplier feasible) {
        if (!byValue(n)) return viable(weight(skill, n, h, tags), feasible);
        Skill k = skill.underlying();
        return k.servesNeed(n) && k.tier(h) > 0 && k.tagWeight(tags) > 0 && feasible.getAsBoolean();
    }

    private static boolean viable(double w, BooleanSupplier feasible) {
        return w > 0 && feasible.getAsBoolean();
    }

    /**
     * 当前需要 n 的主技能；running = 上一 tick 选中的（null = 没有）。running 仍是可行候选且承诺 &gt; 0 → 留着；running 声明选择层承诺（Skill.holdsSelection）且仍在
     * 最低可行兜底层 → 留着；同一需要、各候选权重与最低可行兜底层都没变 → 留着；
     * 否则在最低可行兜底层里、可行且权重 &gt; 0 的候选中按权重抽（只剩一个时不抽签）。没有可行候选返回 null。
     * 按期望值选的需要（{@link #byValue}）：最低层里先扣偏好的使用代价，再去掉比最优低超过近似平手带的（在跑的放宽 {@link #KEEP_BAND} 倍），在跑的还在平手里、且份额没塌半或它本身就是扣完代价后最好的就留着
     * （新做法进了平手、在跑的份额没塌半不重抽：平手之间换不换结果一样；份额塌半但它最好也不换，免得两项在带边上来回）；
     * 权重没变不再单独算留着的理由（承诺期间份额塌了的，承诺一过照份额判）。承诺 &gt; 0 与 holdsSelection 照旧不看带宽。重抽见 {@link WeightedChoice#nearTie}
     */
    public Skill choose(Need n, Snapshot s, HabitView h, Rng unitRng, Skill running) {
        long tags = s.needTags;
        boolean byValue = byValue(n);
        int keep = -1, low = Integer.MAX_VALUE;
        Skill run = running == null ? null : running.underlying();
        if (byValue && (fallback == null || lastHabit != h)) fallback = new HabitCentre(lastHabit = h);
        Arrays.fill(ok, false);
        Arrays.fill(w, 0);
        int[] group = byNeed[n.ordinal()];
        for (int i : group) {
            Entry e = entries.get(i);
            Skill k = e.skill().underlying();
            if (s.self.firingFromSeat() && !k.supportsMountedFire()) continue;
            HabitView eh = e.habit() != null ? e.habit() : h;
            if (byValue) {
                int tier = k.tier(eh);
                double tag = k.tagWeight(tags);
                if (tier <= 0 || tag <= 0 || !e.feasible().getAsBoolean()) continue;
                ok[i] = true;
                v[i] = e.value().getAsDouble();
                pr[i] = k.preference(eh);
                w[i] = Math.max(0, pr[i]) * Skill.tierFactor(tier) * tag;
                rf[i] = k.preference(reference[i] == null ? fallback : reference[i]);
            } else {
                w[i] = Skill.weight(k, eh, tags);
                v[i] = Double.NaN;
                if (!viable(w[i], e.feasible())) {
                    w[i] = 0;
                    continue;
                }
                ok[i] = true;
            }
            lv[i] = ok[i] ? Math.max(0, e.skill().underlying().fallback(n)) : Integer.MAX_VALUE;
            if (!ok[i]) continue;
            low = Math.min(low, lv[i]);
            if (e.skill().underlying() == run) keep = i;
        }
        for (int i : group) if (ok[i] && lv[i] != low) ok[i] = false;
        double band = byValue ? NeedLayer.Table.get().tieBand() : 0, best = Double.NEGATIVE_INFINITY;
        if (byValue) {
            if (n == Need.FIGHT && s.host.shots != null) compareWeapons(group);
            WeightedChoice.prefCost(v, ok, pr, rf, NeedLayer.Table.get().prefCost());
            for (int i : group) if (ok[i] && Double.isFinite(v[i])) best = Math.max(best, v[i]);
            for (int i : group) {
                if (ok[i] && Double.isFinite(v[i]) && v[i] < best - (i == keep ? KEEP_BAND : 1) * band) ok[i] = false;
                if (!ok[i]) w[i] = 0;
            }
        }
        boolean sameNeed = n == lastNeed && low == lastLow;
        boolean same = sameNeed && Arrays.equals(w, lastW) && Arrays.equals(ok, drawSet);
        double lowSum = 0;
        for (int i : group) if (ok[i]) lowSum += w[i];
        boolean shareHeld = byValue
                ? sameNeed && keep >= 0 && ok[keep] && (lowSum <= 0 || drawShare <= 0 || w[keep] / lowSum >= drawShare * RESHARE || v[keep] >= best)
                : sameNeed && keep >= 0 && ok[keep] && Arrays.equals(ok, drawSet) && drawShare > 0 && lowSum > 0 && w[keep] / lowSum >= drawShare * RESHARE;
        lastNeed = n;
        System.arraycopy(w, 0, lastW, 0, w.length);
        lastLow = low;
        if (keep >= 0) {
            Entry current = entries.get(keep);
            if (current.commitment().getAsDouble() > 0 || shareHeld) return run;
            if ((same && !byValue || lv[keep] == low && current.holds().getAsBoolean()) && !challenged(run, s)) return run;
        }
        int pick;
        if (byValue) pick = WeightedChoice.nearTie(v, w, ok, Double.POSITIVE_INFINITY, unitRng);
        else {
            int alive = 0;
            for (boolean b : ok) if (b) alive++;
            pick = -1;
            if (alive == 1) {
                for (int i = 0; i < ok.length; i++) if (ok[i]) pick = i;
            } else if (alive > 1) {
                double r = unitRng.nextDouble() * lowSum;
                for (int i = 0; i < ok.length; i++) {
                    if (!ok[i]) continue;
                    pick = i;
                    r -= w[i];
                    if (r < 0) break;
                }
            }
        }
        if (pick < 0) return null;
        drawShare = lowSum > 0 ? w[pick] / lowSum : 1;
        System.arraycopy(ok, 0, drawSet, 0, ok.length);
        return entries.get(pick).skill().underlying();
    }

    // BOWUSE1228
    private void compareWeapons(int[] group) {
        double shot = Double.NEGATIVE_INFINITY, walk = Double.NEGATIVE_INFINITY;
        for (int i : group) if (ok[i] && Double.isFinite(v[i])) {
            var skill = entries.get(i).skill().underlying();
            if (skill instanceof FightStyle.Shooting) shot = Math.max(shot, v[i]);
            if (skill instanceof FightStyle.Walking) walk = Math.max(walk, v[i]);
        }
        if (!Double.isFinite(shot)) return;
        for (int i : group) if (ok[i]) {
            var skill = entries.get(i).skill().underlying();
            if (skill instanceof FightStyle.Shooting && v[i] < Math.max(shot, walk)
                    || skill instanceof FightStyle.Walking && walk < shot) ok[i] = false;
        }
    }

    private boolean challenged(Skill running, Snapshot s) {
        if (!(running instanceof FightStyle style) || !style.yieldsHold(s)) return false;
        for (int i = 0; i < entries.size(); i++) {
            if (ok[i] && entries.get(i).skill().underlying() instanceof FightStyle other && other != style
                    && other.opensCompetition(s)) return true;
        }
        return false;
    }

    /** [need-u] 诊断（R4-7）：上一次 choose 的需要下各候选「id=权重」，按期望值选的需要另附「/扣完使用代价的期望血量差」；没抽过为空串 */
    String lastWeightsLine() {
        if (lastNeed == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            if (!entries.get(i).serves(lastNeed)) continue;
            b.append(b.length() == 0 ? "" : " ").append(entries.get(i).skill().id()).append('=').append(String.format(java.util.Locale.ROOT, "%.3f", lastW[i]));
            if (byValue(lastNeed) && !Double.isNaN(v[i])) b.append('/').append(String.format(java.util.Locale.ROOT, "%.1f", v[i]));
        }
        return b.toString();
    }

    /**
     * 每兵独立的选择随机流（v3.1 §2.5「不从全局流抽」）：SplittableRandom，不经 Rng.of（不计 Rng.DRAWS，AC-CMD-1 决策记录的抽签数不变），
     * 不受 Rng.Centre 影响（那只管出兵抽习惯）
     */
    public static Rng stream(long seed) {
        SplittableRandom g = new SplittableRandom(seed);
        return new Rng() {
            public double nextDouble() { return g.nextDouble(); }
            public float nextFloat() { return g.nextFloat(); }
            public int nextInt(int bound) { return g.nextInt(bound); }
            public long nextLong() { return g.nextLong(); }
            public boolean nextBoolean() { return g.nextBoolean(); }
            public double nextGaussian() { return g.nextGaussian(); }
        };
    }

    /** 选择流的种子：兵名派生，加盐与别的派生流错开 */
    public static long seed(String name) {
        return (name == null ? 0 : name.hashCode()) * 0x9E3779B97F4A7C15L ^ 0x5E1EC7L;
    }
}
