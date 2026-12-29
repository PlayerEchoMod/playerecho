package io.github.noncontextual.playerecho.brain.core;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 均匀网格（docs/SKILLS.md §3.9），纯计算。每 tick 由宿主把全服玩家按 16 格的列格子放进去一次（O(P)），
 * 每名兵查自己半径覆盖到的格子、按平方距离筛，不再每兵做一次世界的实体框查询。
 */
public final class SpatialGrid {
    public static final int CELL = 16;

    /** 一个条目：实体 id、位置、附带的对象（宿主放实体本身） */
    public record Entry<T>(int id, double x, double y, double z, T ref) {}

    // Long.hashCode folds packed columns to x ^ z, clustering nearby cells on every dense probe.
    private final Long2ObjectLinkedOpenHashMap<List<Entry<?>>> cells = new Long2ObjectLinkedOpenHashMap<>();
    private int size;
    private record Column(int x, int z, List<Entry<?>> entries) {}
    private List<Column> occupied;

    public void clear() {
        cells.clear();
        occupied = null;
        size = 0;
    }

    public int size() {
        return size;
    }

    /** docs/design/perf_parallel_decide.md S01 */
    public void prepareReadOnly() {
        occupied();
    }

    public <T> void add(int id, double x, double y, double z, T ref) {
        long key = key(cell(x), cell(z));
        var entries = cells.get(key);
        if (entries == null) {
            entries = new ArrayList<>(4);
            cells.put(key, entries);
            occupied = null;
        }
        entries.add(new Entry<>(id, x, y, z, ref));
        size++;
    }

    /** (x, y, z) 半径 r 内（三维平方距离）的条目 */
    @SuppressWarnings("unchecked")
    public <T> void query(double x, double y, double z, double r, Consumer<Entry<T>> out) {
        queryColumns(x, y, z, r, Double.POSITIVE_INFINITY, false, out);
    }

    /** 同一索引的水平圆柱查询；不另建表，楼层间不互算贴身占位。 */
    public <T> void queryHorizontal(double x, double y, double z, double r, double height, Consumer<Entry<T>> out) {
        queryColumns(x, y, z, r, height, true, out);
    }

    /** Returns actual column probes for package-local equivalence/cost tests; public queries discard the count. */
    <T> long queryColumns(double x, double y, double z, double r, double height, boolean horizontal, Consumer<Entry<T>> out) {
        int c0 = cell(x - r), c1 = cell(x + r), d0 = cell(z - r), d1 = cell(z + r);
        if (cells.isEmpty() || c0 > c1 || d0 > d1) return 0;
        long area = ((long)c1 - c0 + 1) * ((long)d1 - d0 + 1);
        double r2 = r * r;
        long probes = 0;
        // Broad sparse queries avoid probing empty columns. Small/dense queries retain their old lookup path.
        if (area >= Math.max(16L, 4L * cells.size())) {
            List<Column> columns = occupied();
            for (Column column : columns) {
                probes++;
                if (column.x() < c0 || column.x() > c1 || column.z() < d0 || column.z() > d1) continue;
                accept(column.entries(), x, y, z, r2, height, horizontal, out);
                // A reentrant consumer may add/clear columns. Resume at the old loop cursor, not a stale index.
                if (occupied != columns)
                    return probes + denseColumns(column.x(), column.z() + 1, c1, d0, d1, x, y, z, r2, height, horizontal, out);
            }
        } else return denseColumns(c0, d0, c1, d0, d1, x, y, z, r2, height, horizontal, out);
        return probes;
    }

    private <T> long denseColumns(int firstX, int firstZ, int lastX, int minZ, int maxZ, double x, double y, double z,
                                   double r2, double height, boolean horizontal, Consumer<Entry<T>> out) {
        long probes = 0;
        for (int cx = firstX; cx <= lastX; cx++) {
            for (int cz = cx == firstX ? firstZ : minZ; cz <= maxZ; cz++) {
                probes++;
                List<Entry<?>> column = cells.get(key(cx, cz));
                if (column != null) accept(column, x, y, z, r2, height, horizontal, out);
            }
        }
        return probes;
    }

    private List<Column> occupied() {
        if (occupied == null) {
            var columns = new ArrayList<Column>(cells.size());
            cells.forEach((key, entries) -> columns.add(new Column((int)(key >> 32), (int)(long)key, entries)));
            // Signed coordinates, including negative z; preserve the old nested-loop and insertion order exactly.
            columns.sort(java.util.Comparator.comparingInt(Column::x).thenComparingInt(Column::z));
            occupied = columns;
        }
        return occupied;
    }

    @SuppressWarnings("unchecked")
    private static <T> void accept(List<Entry<?>> column, double x, double y, double z, double r2, double height,
                                    boolean horizontal, Consumer<Entry<T>> out) {
        for (Entry<?> e : column) {
            double dx = e.x() - x, dy = e.y() - y, dz = e.z() - z;
            if (Math.abs(dy) < height && dx * dx + dz * dz + (horizontal ? 0 : dy * dy) <= r2) out.accept((Entry<T>) e);
        }
    }

    private static int cell(double v) {
        return Math.floorDiv((int) Math.floor(v), CELL);
    }

    private static long key(int cx, int cz) {
        return CellKey.column(cx, cz);
    }
}
