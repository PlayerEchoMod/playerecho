package io.github.noncontextual.playerecho.brain.control.route.coarse;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;

/** 测量用（GameTest 诊断）：粗网格上只走路能到的节点全集、格所在节点、格分类说明。不进决策 */
public final class CoarseProbe {
    private CoarseProbe() {}

    public static long anchor(CoarseRoute r, BlockGrid g, int x, int y, int z) {
        return r.anchor(g, x, y, z);
    }

    /** (x, y, z) 是可站格时它所在的节点，否则 −1 */
    public static long nodeAt(CoarseRoute r, BlockGrid g, int x, int y, int z) {
        return r.grid.nodeAt(g, x, y, z);
    }

    /** 从 start 沿走路边（同 A* 的 walkEdges）能到的全部节点，至多 max 个 */
    public static LongLinkedOpenHashSet reach(CoarseRoute r, BlockGrid g, long start, int max) {
        LongLinkedOpenHashSet seen = new LongLinkedOpenHashSet();
        LongArrayFIFOQueue q = new LongArrayFIFOQueue();
        seen.add(start);
        q.enqueue(start);
        while (!q.isEmpty() && seen.size() < max) {
            long n = q.dequeueLong();
            int k = CoarseGrid.band(n);
            if (k == 0) continue;
            CoarseGrid.Box b = r.grid.box(g, CoarseGrid.cx(n), CoarseGrid.sy(n), CoarseGrid.cz(n));
            if (!b.hasBand(k)) continue;
            if (b.to == null || b.to[k] == null) r.grid.walkEdges(g, b, k);
            for (long t : b.to[k]) if (seen.add(t)) q.enqueue(t);
        }
        return seen;
    }

    public static String node(long n) {
        return n < 0 ? "-" : "(" + CoarseGrid.cx(n) + "," + CoarseGrid.sy(n) + "," + CoarseGrid.cz(n) + ")#" + CoarseGrid.band(n);
    }

    /** 一格的粗分类：脚下、脚、头三格的 Cell 位，粗网格算不算可站格 */
    public static String explain(BlockGrid g, int x, int y, int z) {
        int b = g.cell(x, y - 1, z), f = g.cell(x, y, z), h = g.cell(x, y + 1, z);
        return "below=" + bits(b) + " feet=" + bits(f) + " head=" + bits(h) + " spot=" + CoarseGrid.spot(b, f, h) + " standable=" + g.standable(x, y, z);
    }

    static String bits(int c) {
        String[] names = {"OPEN", "LOW", "SOLID", "TALL", "WATER", "AVOID", "PORTAL", "DOOR", "SLOW", "UNLOADED", "HIGH_LOW", "CLIMB", "FIXED", "WEB", "DOWNDRAFT"};
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < names.length; i++) if ((c & (1 << i)) != 0) s.append(s.length() == 0 ? "" : "|").append(names[i]);
        return s.length() == 0 ? "0" : s.toString();
    }
}
