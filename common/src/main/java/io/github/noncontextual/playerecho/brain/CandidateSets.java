package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Skill;

import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;

/**
 * 主技能选择（brain_v3_target §2.5，v3_contracts §1.5；M3）：每兵一份。候选 = 声明了 serves() 的需要类技能（同一实例挂几处合成一条），
 * 熟练度 0 不进候选；权重 = 偏好 × 熟练度系数 × 标签修正。在跑的主技能有承诺时留着它；同一需要下各候选的权重（只随标签与习惯变）没变时也留着，
 * 只在进入需要、局面变了（权重变了）或在跑的那个不可行时重抽。声明一律读 underlying()（MacePack.freeze 等包装不转发 v3 声明）。
 * 一个做法可进几个需要的候选集（Skill.servesNeed，M5-A）；兜底层（Skill.fallback）：只在最低的有可行候选的那一层里抽，更低层出现可行候选也算局面变了。
 * 抽签用调用方给的每兵独立随机流（{@link #stream}），不动全局流与 Rng.DRAWS 计数
 */
public final class CandidateSets {
    /**
     * 一条候选：feasible 由调度方给（上一 tick 挂载门 ∧ 可行性前提 ∧ ready ∧ 开始门，只看不动），commitment 读技能自报；
     * habit = 挂载的习惯（null 用 choose 的 h）
     */
    public record Entry(Skill skill, HabitView habit, BooleanSupplier feasible, DoubleSupplier commitment, BooleanSupplier holds,
                        DoubleSupplier selectionFactor) {
        public Entry(Skill skill, HabitView habit, BooleanSupplier feasible, DoubleSupplier commitment) {
            this(skill, habit, feasible, commitment, () -> false, () -> 1);
        }

        /** 进需要 n 的候选集吗（一个做法可服务几个需要，M5-A） */
        public boolean serves(Need n) {
            return skill.underlying().servesNeed(n);
        }
    }

    private final List<Entry> entries;
    /** 上一次 choose 的需要与各候选权重（下标同 entries，不属该需要的为 0）：没变就不重抽 */
    private Need lastNeed;
    private double[] lastW;
    /** 上一次 choose 有可行候选的最低兜底层（没有为 MAX_VALUE） */
    private int lastLow = Integer.MAX_VALUE;
    /** 上次抽签时中签者在最低兜底层里的权重份额（-1 = 还没抽过）与当时的可行候选；候选集合没变、份额没塌到一半以下不重抽，权重随距离连续变时不每拍换招 */
    private double drawShare = -1;
    private long drawSet;
    private static final double RESHARE = 0.5;
    private final double[] w;
    private final boolean[] ok;
    private final int[] lv;

    public CandidateSets(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        w = new double[this.entries.size()];
        ok = new boolean[this.entries.size()];
        lv = new int[this.entries.size()];
    }

    /** 这个需要有没有声明过的候选（没有 = 该需要仍按 N2 挂载门控跑，见 Brain） */
    public boolean has(Need n) {
        for (Entry e : entries) if (e.serves(n)) return true;
        return false;
    }

    /** 候选为需要 n 的权重：不进 n 的候选集为 0 */
    static double weight(Skill skill, Need n, HabitView h, long tags) {
        return skill.underlying().servesNeed(n) ? Skill.weight(skill, h, tags) : 0;
    }

    /**
     * 候选为需要 n 可用 = 权重 &gt; 0 ∧ 可行（fix-designs R4-7：需要层的可行性 Brain.infeasible 与抽签 choose 共用这一处判据，
     * 需要可行就一定抽得出主技能）；可行只在权重 &gt; 0 时问
     */
    public static boolean viable(Skill skill, Need n, HabitView h, long tags, BooleanSupplier feasible) {
        return viable(weight(skill, n, h, tags), feasible);
    }

    private static boolean viable(double w, BooleanSupplier feasible) {
        return w > 0 && feasible.getAsBoolean();
    }

    /**
     * 当前需要 n 的主技能；running = 上一 tick 选中的（null = 没有）。running 仍是可行候选且承诺 &gt; 0 → 留着；running 声明选择层承诺（Skill.holdsSelection）且仍在
     * 最低可行兜底层 → 留着；同一需要、各候选权重与最低可行兜底层都没变 → 留着；
     * 否则在最低可行兜底层里、可行且权重 &gt; 0 的候选中按权重抽（只剩一个时不抽签）。没有可行候选返回 null
     */
    public Skill choose(Need n, Snapshot s, HabitView h, Rng unitRng, Skill running) {
        long tags = s.needTags;
        int keep = -1, alive = 0, low = Integer.MAX_VALUE;
        double sum = 0;
        Skill run = running == null ? null : running.underlying();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            w[i] = weight(e.skill(), n, e.habit() != null ? e.habit() : h, tags);
            if (w[i] > 0) w[i] *= Math.max(0, e.selectionFactor().getAsDouble());
            ok[i] = viable(w[i], e.feasible());
            lv[i] = ok[i] ? Math.max(0, e.skill().underlying().fallback(n)) : Integer.MAX_VALUE;
            if (!ok[i]) continue;
            low = Math.min(low, lv[i]);
            if (e.skill().underlying() == run) keep = i;
        }
        boolean sameNeed = n == lastNeed && low == lastLow;
        boolean same = sameNeed && lastW != null && Arrays.equals(w, lastW);
        double lowSum = 0;
        long lowSet = 0;
        for (int i = 0; i < entries.size(); i++) if (ok[i] && lv[i] == low) { lowSum += w[i]; lowSet |= 1L << Math.min(i, 63); }
        boolean shareHeld = sameNeed && keep >= 0 && lv[keep] == low && lowSet == drawSet && drawShare > 0 && lowSum > 0 && w[keep] / lowSum >= drawShare * RESHARE;
        lastNeed = n;
        lastW = w.clone();
        lastLow = low;
        if (keep >= 0 && (entries.get(keep).commitment().getAsDouble() > 0 || same || shareHeld || lv[keep] == low && entries.get(keep).holds().getAsBoolean()))
            return entries.get(keep).skill().underlying();
        for (int i = 0; i < entries.size(); i++) {
            if (ok[i] && lv[i] != low) ok[i] = false;
            if (!ok[i]) continue;
            alive++;
            sum += w[i];
        }
        if (alive == 0) return null;
        int pick = -1;
        if (alive == 1) {
            for (int i = 0; i < ok.length; i++) if (ok[i]) pick = i;
        } else {
            double r = unitRng.nextDouble() * sum;
            for (int i = 0; i < ok.length; i++) {
                if (!ok[i]) continue;
                pick = i;
                r -= w[i];
                if (r < 0) break;
            }
        }
        drawShare = sum > 0 ? w[pick] / sum : -1;
        drawSet = lowSet;
        return entries.get(pick).skill().underlying();
    }

    /** [need-u] 诊断（R4-7）：上一次 choose 的需要下各候选「id=权重」；没抽过为空串 */
    String lastWeightsLine() {
        if (lastW == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            if (!entries.get(i).serves(lastNeed)) continue;
            b.append(b.length() == 0 ? "" : " ").append(entries.get(i).skill().id()).append('=').append(String.format(java.util.Locale.ROOT, "%.3f", lastW[i]));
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
