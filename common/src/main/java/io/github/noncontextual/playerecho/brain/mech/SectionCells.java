package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/**
 * Per-world coordinate → cell classification, bucketed by 16³ section. A classification depends only on its own
 * block state, so a block change drops exactly the section that holds it (McBlockGrid.blockChanged). UNLOADED is never
 * stored: an absent chunk must be asked again on every query (the caller already re-checks it).
 */
final class SectionCells implements io.github.noncontextual.playerecho.brain.core.Thrown.Terrain {
    private final int limit;
    private final Long2ObjectOpenHashMap<short[]> sections = new Long2ObjectOpenHashMap<>();
    private long lastKey = Long.MIN_VALUE;
    private short[] last;

    SectionCells(int limit) {this.limit = limit;}

    static long section(int sx, int sy, int sz) {
        return ((long) sx & 0x3FFFFFL) << 42 | ((long) sz & 0x3FFFFFL) << 20 | (long) sy & 0xFFFFFL;
    }

    private static int index(int x, int y, int z) {return (y & 15) << 8 | (z & 15) << 4 | x & 15;}

    private short[] bucket(long key) {
        if (key == lastKey) return last;
        short[] b = sections.get(key);
        if (b != null) {lastKey = key; last = b;}
        return b;
    }

    /** 0 = unknown (every classification has at least one bit) */
    int get(int x, int y, int z) {
        short[] b = bucket(section(x >> 4, y >> 4, z >> 4));
        return b == null ? 0 : b[index(x, y, z)] & 0xFFFF;
    }

    @Override public boolean solid(int x, int y, int z) {
        return Cell.has(peek(x, y, z), Cell.SOLID);
    }

    int peek(int x, int y, int z) {
        short[] b = sections.get(section(x >> 4, y >> 4, z >> 4));
        return b == null ? 0 : b[index(x, y, z)] & 0xFFFF;
    }

    /** DRAFTSECTION1228 */
    final class DraftReader {
        private long key;
        private short[] page;

        int peek(int x, int y, int z) {
            long k = section(x >> 4, y >> 4, z >> 4);
            short[] b = page;
            if (b == null || k != key) {
                b = sections.get(k);
                if (b == null) return 0;
                key = k;
                page = b;
            }
            return b[index(x, y, z)] & 0xFFFF;
        }
    }

    void put(int x, int y, int z, int c) {
        if (c == 0 || (c & Cell.UNLOADED) != 0 || c != (c & 0xFFFF)) return;
        long key = section(x >> 4, y >> 4, z >> 4);
        short[] b = bucket(key);
        if (b == null) {
            // Rare: more distinct sections than any squad searches; start over rather than keep stale-age bookkeeping.
            if (sections.size() >= limit) clear();
            b = new short[4096];
            sections.put(key, b);
            lastKey = key; last = b;
        }
        b[index(x, y, z)] = (short) c;
    }

    /** 只把这一格标回未知（分类只看自己这一格的方块状态）；以前丢整段 4096 格，40 兵同时搭路时每 tick 都在重读（作者 11-13） */
    void invalidate(int x, int y, int z) {
        short[] b = bucket(section(x >> 4, y >> 4, z >> 4));
        if (b != null) b[index(x, y, z)] = 0;
    }

    void dropSection(long key) {
        sections.remove(key);
        if (key == lastKey) {lastKey = Long.MIN_VALUE; last = null;}
    }

    int sections() {return sections.size();}

    void clear() {
        sections.clear();
        lastKey = Long.MIN_VALUE; last = null;
    }
}
