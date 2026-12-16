package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 同一目标的人数饱和（R1126 H7）：同军同目标按入场先后（tick，同 tick 按兵 UUID）排名次。每兵每次出结论登记一次（只写内存）；
 * 名次表每 tick 第一次查询时全军共建一次，不读世界。收益见 {@link #gain}，与留在原处的收益比见 {@link #worth}
 */
public final class PursuerRanks {
    /** 多少 tick 没再登记就当已不在追（兵下线 / 降频跳过决策） */
    public static final int STALE = 40;

    private record Key(UUID army, String world, int target) {}
    private record Mark(Key key, long since, UUID unit, long seen) {}

    private static final Comparator<Mark> ORDER = Comparator.comparingLong(Mark::since).thenComparing(Mark::unit);
    private final Map<UUID, Mark> marks = new LinkedHashMap<>();
    private final Map<Key, List<Mark>> index = new LinkedHashMap<>();
    private long builtAt = Long.MIN_VALUE;
    private long rebuilds, queries;

    /** 登记本兵此刻的目标（target &lt; 0 = 没有目标，撤销登记）；since = 它开始追这个目标的 tick */
    public void mark(UUID unit, UUID army, String world, int target, long since, long now) {
        if (target < 0 || army == null) marks.remove(unit);
        else marks.put(unit, new Mark(new Key(army, world, target), since, unit, now));
    }

    /** 本兵若从 since 起追 target，同军排在它前面的人数（不含自己；读上一 tick 为止的登记） */
    public int ahead(UUID unit, UUID army, String world, int target, long since, long now) {
        if (army == null || target < 0) return 0;
        queries++;
        if (builtAt != now) rebuild(now);
        List<Mark> list = index.get(new Key(army, world, target));
        if (list == null) return 0;
        Mark me = new Mark(null, since, unit, now);
        int lo = 0, hi = list.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ORDER.compare(list.get(mid), me) < 0) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private void rebuild(long now) {
        builtAt = now;
        rebuilds++;
        index.clear();
        marks.values().removeIf(m -> now - m.seen > STALE);
        for (Mark m : marks.values()) index.computeIfAbsent(m.key, k -> new ArrayList<>()).add(m);
        for (List<Mark> list : index.values()) list.sort(ORDER);
    }

    /** 第 k 名（前面 ahead 人）追同一目标的收益：exp(−ahead / half)，half = 每兵习惯 crowd.joinHalf */
    public static double gain(int ahead, double half) {
        return Math.exp(-Math.max(0, ahead) / Math.max(1e-6, half));
    }

    /** 追这个目标比留在原处（收益 stay = 每兵习惯 crowd.joinStay）值不值 */
    public static boolean worth(int ahead, double half, double stay) {
        return gain(ahead, half) >= stay;
    }

    /** 同上，按目标种类：玩家（含假人、敌方士兵）不吃饱和、照旧全军上（作者 11-26「只对生物饱和」，R1126 H7） */
    public static boolean worth(boolean player, int ahead, double half, double stay) {
        return player || worth(ahead, half, stay);
    }

    public long rebuilds() { return rebuilds; }
    public long queries() { return queries; }
}
