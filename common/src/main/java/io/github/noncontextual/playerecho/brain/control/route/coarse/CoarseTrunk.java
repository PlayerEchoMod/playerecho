package io.github.noncontextual.playerecho.brain.control.route.coarse;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 按军共享的细主干路（docs/design/movement_fit_o11.md §2.4）：粗路线上每一段（{@link CoarseRoute.Waypoint#seg}）一条逐格的只走路路径，
 * 缓存键（军，段首节点，段尾节点），版本 = 段内各路标所在盒子的 stamp 且盒子没标脏（{@link CoarseGrid#clean}）。
 * 一段只有一个搜索在跑；同军走到这段的兵都用自己本 tick 的节点额度推进它，所以一军几十名兵合起来只做一次（不按兵计）。
 * 段的两端是「接缝格」：段尾路标附近（±1 格、上下 1 格）第一个细网格可站的格，前一段的终点与后一段的起点是同一格，拼起来连续。
 */
public final class CoarseTrunk {
    public enum Status { READY, RUNNING, FAILED }

    /** used = 这次推进实际展开的节点数（调用方记进 NavBudget） */
    public record Got(Status status, Path path, int used) {}

    private record Key(Object army, long from, long to) {}

    private static final class Seg {
        final long[] boxes, stamps;
        PathSearch search;
        Path path;
        boolean failed;

        Seg(long[] boxes, long[] stamps) {
            this.boxes = boxes; this.stamps = stamps;
        }
    }

    /** 缓存段数上限（超了丢最久没用的） */
    static final int MAX_SEGS = 2048;

    private final CoarseGrid grid;
    private final LinkedHashMap<Key, Seg> segs = new LinkedHashMap<>(16, 0.75f, true);
    /** 统计（测试读）：起过的段搜索、展开的节点、搜不通的段 */
    public long searches, expanded, failures;

    CoarseTrunk(CoarseGrid grid) {
        this.grid = grid;
    }

    void clear() {
        segs.clear();
    }

    /**
     * span = 一段：段内各路标加下一段的段首（最后一段则到路线终点）。已备好返回 READY 与路径；在算就用 budget 个节点推进（RUNNING，可能这次推完变 READY）；
     * 段内细网格只走路连不通 FAILED（调用方上报这一段的粗边）。g / p 是推进它的这名兵的网格与参数（只走路，与兵的习惯无关：Style.NONE）
     */
    public Got get(Object army, List<CoarseRoute.Waypoint> span, BlockGrid g, NavParams p, int budget) {
        CoarseRoute.Waypoint a = span.get(0), b = span.get(span.size() - 1);
        Key k = new Key(army, a.node(), b.node());
        Seg s = segs.get(k);
        if (s != null && !valid(s)) {
            segs.remove(k);
            s = null;
        }
        if (s == null) {
            long[] boxes = new long[span.size()], stamps = new long[span.size()];
            for (int i = 0; i < span.size(); i++) {
                long n = span.get(i).node();
                boxes[i] = CoarseGrid.boxOf(n);
                // 标脏的盒子先重建（否则按旧 stamp 记下的段下次又判过期，每次都重搜）
                grid.box(g, CoarseGrid.cx(n), CoarseGrid.sy(n), CoarseGrid.cz(n));
                stamps[i] = grid.stampOf(boxes[i]);
            }
            s = new Seg(boxes, stamps);
            long from = seam(g, a), to = seam(g, b);
            if (from == NONE || to == NONE) s.failed = true;
            else s.search = new PathSearch(g, p, Moves.unpackX(from), Moves.unpackY(from), Moves.unpackZ(from),
                    new PathSearch.Goal(Moves.unpackX(to), Moves.unpackY(to), Moves.unpackZ(to), 0), false, Moves.Style.NONE);
            searches++;
            segs.put(k, s);
            while (segs.size() > MAX_SEGS) segs.remove(segs.keySet().iterator().next());
        }
        if (s.failed) return new Got(Status.FAILED, null, 0);
        if (s.path != null) return new Got(Status.READY, s.path, 0);
        int used = s.search.step(budget);
        expanded += used;
        PathSearch.Status st = s.search.status();
        if (st == PathSearch.Status.RUNNING) return new Got(Status.RUNNING, null, used);
        Path found = s.search.path();
        s.search = null;
        if (st != PathSearch.Status.FOUND || !found.complete()) {
            s.failed = true;
            failures++;
            return new Got(Status.FAILED, null, used);
        }
        s.path = found;
        return new Got(Status.READY, found, used);
    }

    private boolean valid(Seg s) {
        for (int i = 0; i < s.boxes.length; i++) if (!grid.clean(s.boxes[i], s.stamps[i])) return false;
        return true;
    }

    static final long NONE = Long.MIN_VALUE;

    /** 路标 w 的接缝格：代表格本身，或水平 ±1、上下 1 格内第一个细网格可站的格（固定顺序，同一地形同一格） */
    static long seam(BlockGrid g, CoarseRoute.Waypoint w) {
        for (int dy = 0; dy <= 2; dy++) {
            int y = w.y() + (dy == 0 ? 0 : dy == 1 ? 1 : -1);
            for (int d = 0; d < 9; d++) {
                int x = w.x() + (d == 0 ? 0 : (d - 1) % 3 - 1), z = w.z() + (d == 0 ? 0 : (d - 1) / 3 - 1);
                if (d > 0 && x == w.x() && z == w.z()) continue;
                if (g.standable(x, y, z)) return Moves.pack(x, y, z);
            }
        }
        return NONE;
    }

    /** 连起来：各段首尾是同一接缝格，后一段的第一格不重复；完整与否由调用方定 */
    public static Path concat(List<Path> parts, boolean complete) {
        List<Path.Step> steps = new ArrayList<>();
        for (Path q : parts) {
            int from = steps.isEmpty() ? 0 : 1;
            for (int i = from; i < q.size(); i++) steps.add(q.get(i));
        }
        return new Path(List.copyOf(steps), complete);
    }

    /**
     * 并排（§2.4 作者 11-20「3 格宽三个人并排都能走呀」）：把主干路上平走的一串格向行进方向的侧面挪 lane 格（−1…1：三格宽三人并排；挪一格时进出主干路都是相邻格），
     * 只在挪过去的格可站、同高、与前一格之间能平走时挪，否则这一格回到主干路上（窄处自动并成单列）。返回新路径；lane = 0 原样
     */
    public static Path offset(BlockGrid g, Path t, int lane) {
        if (lane == 0 || t.size() < 3) return t;
        lane = Integer.signum(lane);
        List<Path.Step> out = new ArrayList<>(t.size());
        out.add(t.get(0));
        for (int i = 1; i < t.size(); i++) {
            Path.Step s = t.get(i), prev = t.get(i - 1), shifted = s;
            int dx = Integer.signum(s.x() - prev.x()), dz = Integer.signum(s.z() - prev.z());
            boolean flat = s.kind() == Moves.Kind.WALK && s.y() == prev.y() && (s.edits() == null || s.edits().length == 0) && (dx == 0) != (dz == 0)
                    && i + 1 < t.size();
            if (flat) {
                // 侧向 = 行进方向转 90°；从 lane 往 0 退，取第一个能站、能从上一格走过来的
                for (int o = lane; o != 0; o -= Integer.signum(lane)) {
                    int x = s.x() - dz * o, z = s.z() + dx * o;
                    Path.Step last = out.get(out.size() - 1);
                    if (last.y() != s.y() || Math.abs(x - last.x()) > 1 || Math.abs(z - last.z()) > 1) continue;
                    if (!sideClear(g, s.x(), s.y(), s.z(), x, z) || !g.standable(x, s.y(), z) || !g.walkClear(last.x(), last.y(), last.z(), x, z)) continue;
                    if (x != last.x() && z != last.z() && (!g.standable(x, s.y(), last.z()) || !g.standable(last.x(), s.y(), z))) continue;
                    shifted = new Path.Step(x, s.y(), z, Moves.Kind.WALK, null);
                    break;
                }
            }
            Path.Step last = out.get(out.size() - 1);
            // 从挪开的格回主干路：斜着回要两个角格都能站
            if (shifted == s && (last.x() != prev.x() || last.z() != prev.z())) {
                if (Math.abs(s.x() - last.x()) > 1 || Math.abs(s.z() - last.z()) > 1 || s.y() != last.y()
                        || s.x() != last.x() && s.z() != last.z() && (!g.standable(s.x(), s.y(), last.z()) || !g.standable(last.x(), s.y(), s.z()))) {
                    out.add(prev);
                }
            }
            out.add(shifted);
        }
        return new Path(List.copyOf(out), t.complete());
    }

    /** 主干路格到侧移格之间（含）每一格都可站：中间隔着墙 / 坑就不挪 */
    private static boolean sideClear(BlockGrid g, int x0, int y, int z0, int x1, int z1) {
        int n = Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0));
        for (int i = 1; i < n; i++) {
            int x = x0 + (x1 - x0) * i / n, z = z0 + (z1 - z0) * i / n;
            if (!g.standable(x, y, z)) return false;
        }
        return true;
    }
}
