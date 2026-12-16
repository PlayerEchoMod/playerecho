package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** BF1127 G3（docs/COLLAB.md §10.1）：PathSearch.joinedSteps 按起点格共享，方块变化失效（LW1207：带步数） */
public final class ReachCache {
    private ReachCache() {}

    static final int LIMIT = 512, TTL = 40;

    private record Entry(long key, int ring, int maxDy, int x0, int y0, int z0, int x1, int y1, int z1, long born, Long2IntOpenHashMap steps) {}

    private static final Map<Object, List<Entry>> WORLDS = new java.util.WeakHashMap<>();

    /** 测量：漫水次数 / 漫过的格、命中次数 */
    public static long floods, cells, hits;

    /** 与 (x, y, z) 相连的格；网格不是全服共享视图（没有 worldKey）时现算不存 */
    public static LongSet joined(BlockGrid g, NavParams p, int x, int y, int z, int ring, int maxDy) {
        return steps(g, p, x, y, z, ring, maxDy).keySet();
    }

    /** 相连的格离 (x, y, z) 的步数；不相连查出 -1 */
    public static Long2IntOpenHashMap steps(BlockGrid g, NavParams p, int x, int y, int z, int ring, int maxDy) {
        Object w = g.worldKey();
        if (w == null) return flood(g, p, x, y, z, ring, maxDy);
        long now = g.gameTime(), key = Moves.pack(x, y, z);
        List<Entry> es = WORLDS.computeIfAbsent(w, k -> new ArrayList<>());
        for (int i = es.size() - 1; i >= 0; i--) {
            Entry e = es.get(i);
            if (e.key != key || e.ring != ring || e.maxDy != maxDy) continue;
            if (now - e.born <= TTL && now >= e.born) {
                hits++;
                return e.steps;
            }
            es.remove(i);
        }
        Long2IntOpenHashMap set = flood(g, p, x, y, z, ring, maxDy);
        if (es.size() >= LIMIT) es.clear();
        es.add(new Entry(key, ring, maxDy, x - ring - 2, y - maxDy - p.maxFallWater() - 1, z - ring - 2, x + ring + 2, y + maxDy + 3, z + ring + 2, now, set));
        return set;
    }

    private static Long2IntOpenHashMap flood(BlockGrid g, NavParams p, int x, int y, int z, int ring, int maxDy) {
        floods++;
        Long2IntOpenHashMap set = PathSearch.joinedSteps(g, p, x, y, z, ring, maxDy);
        cells += set.size();
        return set;
    }

    /** 方块变化（McBlockGrid.blockChanged）：包围盒含这一格的条目丢掉 */
    public static void blockChanged(Object world, int x, int y, int z) {
        List<Entry> es = WORLDS.get(world);
        if (es == null) return;
        es.removeIf(e -> x >= e.x0 && x <= e.x1 && y >= e.y0 && y <= e.y1 && z >= e.z0 && z <= e.z1);
    }

    public static void clear() {
        WORLDS.clear();
    }
}
