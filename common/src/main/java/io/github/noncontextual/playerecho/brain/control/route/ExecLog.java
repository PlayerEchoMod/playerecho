package io.github.noncontextual.playerecho.brain.control.route;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 预测 T 对实测 T（movement_fit_o11 §2.7 M6、§2.7 修订「先量后改」）：每段执行结束记一条（预测 T 取 Primitives、实测 T、手段族、地形类）。
 * 一段 = 跟着同一条路（PathFollow 的同一个 Path，经 Primitives.Steps 读）走过的部分：走到终点（done）或被换掉 / 清掉（replaced，只算已走过的那几步）。
 * 预测 = Primitives.pathTime(起点 → 走到的那一步)，和打分时 EditPath / Walk 的 T 同一口径。debug 类别 route（默认关，关时宿主一行判断就返回）。
 * M0 的测量读 {@link #listen}（每条结束时回调）或 {@link #snapshot}；日志行前缀 EXEC-SEG
 */
public final class ExecLog {
    public static final boolean ON = io.github.noncontextual.playerecho.brain.core.DebugCat.ROUTE.on;
    /** 少于这么多步的段不记（换路频繁时的碎段，预测、实测都只有几 tick，比值没意义） */
    public static final int MIN_STEPS = 3;

    /** 一条记录。outcome = done / replaced；steps = 走过的步数 */
    public record Entry(String who, MeansFamily family, String terrain, double predicted, int actual, int steps, String outcome, long end) {
    }

    /** 每兵一份（放在 PathFollow 上） */
    public static final class Track {
        Primitives.Steps path;
        int start, index;
    }

    /** 同宿主日志同名（playerecho）；不经根包 PlayerEcho，route 不依赖宿主 */
    private static final org.slf4j.Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;
    private static final List<Entry> ENTRIES = new CopyOnWriteArrayList<>();
    private static final List<Consumer<Entry>> LISTENERS = new CopyOnWriteArrayList<>();
    static final int KEEP = 20000;

    private ExecLog() {}

    public static void reset() {
        ENTRIES.clear();
    }

    /**
     * 跟路每 tick 调一次（Navigator 在 PathFollow.tick 之后）：current = 现在跟的路（null = 没路），index = 走到第几步，done = 走到了终点。
     * 路换了 / 没了先把上一段结束；done 时结束这一段
     */
    public static void follow(Track t, String who, Primitives.Steps current, int index, boolean done, int now, double swimTicks) {
        if (t.path != null && t.path != current) close(t, who, now, swimTicks, "replaced");
        if (current == null) return;
        if (t.path == null) {
            t.path = current;
            t.start = now;
        }
        t.index = Math.max(t.index, index);
        if (done) {
            t.index = current.size() - 1;
            close(t, who, now, swimTicks, "done");
        }
    }

    private static void close(Track t, String who, int now, double swimTicks, String outcome) {
        Primitives.Steps p = t.path;
        int idx = Math.min(t.index, p.size() - 1), start = t.start;
        t.path = null;
        t.index = 0;
        if (idx < MIN_STEPS) return;
        double predicted = Primitives.pathTime(p, 0, swimTicks, null) - Primitives.pathTime(p, idx, swimTicks, null);
        Entry e = new Entry(who, family(p, idx), terrain(p, idx), predicted, now - start, idx, outcome, now);
        if (ENTRIES.size() >= KEEP) ENTRIES.remove(0);
        ENTRIES.add(e);
        LOG.info(String.format(java.util.Locale.ROOT, "EXEC-SEG %s family=%s terrain=%s predicted=%.1f actual=%d steps=%d outcome=%s",
                who, e.family(), e.terrain(), predicted, e.actual(), idx, outcome));
        for (Consumer<Entry> l : LISTENERS) l.accept(e);
    }

    /** 走过部分的手段族：放过块 BUILD、只挖 DIG、过半是水路 SWIM、其余 WALK */
    static MeansFamily family(Primitives.Steps p, int idx) {
        int placed = 0, mined = 0, swim = 0;
        for (int i = 1; i <= idx; i++) {
            placed += p.placed(i);
            if (p.stepKind(i) == Primitives.StepKind.BREAK) mined++;
            if (p.stepKind(i) == Primitives.StepKind.SWIM) swim++;
        }
        return placed > 0 ? MeansFamily.BUILD : mined > 0 ? MeansFamily.DIG : 2 * swim > idx ? MeansFamily.SWIM : MeansFamily.WALK;
    }

    /** 走过部分的地形类：跳坑 gap、水路 water、上 ≥ 2 级 climb、下 ≥ 2 级 descend、其余 flat */
    static String terrain(Primitives.Steps p, int idx) {
        int up = 0, down = 0, gap = 0, swim = 0;
        for (int i = 1; i <= idx; i++) {
            if (p.stepKind(i) == Primitives.StepKind.PARKOUR) gap++;
            if (p.stepKind(i) == Primitives.StepKind.SWIM) swim++;
            if (p.y(i) > p.y(i - 1)) up++;
            if (p.y(i) < p.y(i - 1)) down++;
        }
        return gap > 0 ? "gap" : swim > 0 ? "water" : up >= 2 ? "climb" : down >= 2 ? "descend" : "flat";
    }
}
