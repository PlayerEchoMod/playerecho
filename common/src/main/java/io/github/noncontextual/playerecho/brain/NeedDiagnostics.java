package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** brain_model.md §9 */
public final class NeedDiagnostics {
    private NeedDiagnostics() {}

    /** 需要层 N1 观测（brain_model §9，剖析开着时 Brain 每个决策 tick 记一次；服务端线程读写） */
    private static final Need[] NEED_VALUES = Need.values();
    private static final long[] needTicks = new long[NEED_VALUES.length], needGrants = new long[NEED_VALUES.length], needMismatch = new long[NEED_VALUES.length];
    private static long needSwitches, needDwellSum;
    /** "当前需要 挂载id" → {授予次数, 不服务当前需要的次数} */
    private static final Map<String, long[]> needCells = new TreeMap<>();
    /** 分到通道却没标角色的挂载 id → 次数 */
    private static final Map<String, Long> needUnmapped = new TreeMap<>();

    /** 调试：每兵需要与各需要分数（Brain.needLog 的实现；InputSession.debug 开时由宿主装上） */
    public static void logUrgencies(String unit, Snapshot s, String extra) {
        StringBuilder b = new StringBuilder();
        var all = Need.values();
        for (int i = 0; i < all.length && i < s.needUrgency.length; i++)
            b.append(' ').append(all[i].key()).append('=').append(Double.isInfinite(s.needUrgency[i]) ? "-" : String.format(Locale.ROOT, "%.2f", s.needUrgency[i]))
                    .append(Double.isNaN(s.needValue[i]) ? "" : String.format(Locale.ROOT, "(%.1f)", s.needValue[i]));
        b.append(extra);
        ModLog.LOG.info("[need-u] {} t{} need={} primary={} tags={}{}", unit, s.tick, s.need, s.primary, Long.toBinaryString(s.needTags), b);
    }

    static void tick(Need n, long dwell) {
        needTicks[n.ordinal()]++;
        if (dwell >= 0) {
            needSwitches++;
            needDwellSum += dwell;
        }
    }

    static void grant(Need n, String mount, boolean serves) {
        long[] c = needCells.computeIfAbsent(n + " " + mount, k -> new long[2]);
        c[0]++;
        needGrants[n.ordinal()]++;
        if (!serves) {
            c[1]++;
            needMismatch[n.ordinal()]++;
        }
    }

    static void unmapped(String mount) {
        needUnmapped.merge(mount, 1L, Long::sum);
    }

    public static void reset() {
        Arrays.fill(needTicks, 0);
        Arrays.fill(needGrants, 0);
        Arrays.fill(needMismatch, 0);
        needSwitches = needDwellSum = 0;
        needCells.clear();
        needUnmapped.clear();
    }

    /**
     * 需要层 N1 观测表（GameTest 打印）：各需要的兵·tick 占比、切换次数与平均保持时长；不一致率 = 分到通道的 NEED 类挂载中不服务当前需要的比例，
     * 先按当前需要汇总，再逐格（当前需要, 挂载 id）列出授予数 / 不一致数；最后列分到通道却没标角色的挂载
     */
    public static String report() {
        long total = 0;
        for (long t : needTicks) total += t;
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "[need] unitTicks=%d switches=%d meanDwell=%.1f |", total, needSwitches,
                needSwitches == 0 ? Double.NaN : (double) needDwellSum / needSwitches));
        for (var n : NEED_VALUES)
            b.append(String.format(Locale.ROOT, " %s=%.1f%%(mismatch %d/%d=%.1f%%)", n, total == 0 ? 0 : 100.0 * needTicks[n.ordinal()] / total,
                    needMismatch[n.ordinal()], needGrants[n.ordinal()], needGrants[n.ordinal()] == 0 ? 0 : 100.0 * needMismatch[n.ordinal()] / needGrants[n.ordinal()]));
        b.append("\n[need] cells (need mount granted/mismatch):");
        for (var e : needCells.entrySet()) b.append(String.format(Locale.ROOT, "\n  %s %d/%d", e.getKey(), e.getValue()[0], e.getValue()[1]));
        if (!needUnmapped.isEmpty()) b.append("\n[need] unmapped granted mounts: ").append(needUnmapped);
        return b.toString();
    }
}
