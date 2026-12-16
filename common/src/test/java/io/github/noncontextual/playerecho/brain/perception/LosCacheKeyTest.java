package io.github.noncontextual.playerecho.brain.perception;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** P3a #5：LosCache 换成原始 long 键的表；同一串 get / put / 过期清理在两种表上结果相同（含负 id、高位 id） */
class LosCacheKeyTest {
    @Test
    void primitiveTableMatchesBoxedTableOnRandomOps() {
        Random r = new Random(5);
        Map<Long, long[]> boxed = new HashMap<>();
        Long2ObjectOpenHashMap<long[]> prim = new Long2ObjectOpenHashMap<>();
        int[] ids = new int[64];
        for (int i = 0; i < ids.length; i++) ids[i] = i < 4 ? new int[]{-1, Integer.MIN_VALUE, Integer.MAX_VALUE, 0}[i] : r.nextInt(5000) - 100;
        for (long tick = 0; tick < 4000; tick++) {
            for (int k = 0; k < 20; k++) {
                long key = LosCache.key(ids[r.nextInt(ids.length)], ids[r.nextInt(ids.length)]);
                long[] a = boxed.get(key), b = prim.get(key);
                assertEquals(a == null, b == null);
                if (a != null) assertArrayEquals(a, b);
                if (a == null || r.nextInt(3) == 0) {
                    long[] v = {tick, r.nextLong()};
                    boxed.put(key, v);
                    prim.put(key, v.clone());
                }
            }
            final long now = tick;
            if (now % 40 == 0) {
                boxed.values().removeIf(v -> now - v[0] > 40);
                prim.values().removeIf(v -> now - v[0] > 40);
            }
            assertEquals(boxed.size(), prim.size());
        }
    }

    @Test
    void keyKeepsBothIdsDistinct() {
        assertNotEquals(LosCache.key(1, 2), LosCache.key(2, 1));
        assertNotEquals(LosCache.key(-1, 0), LosCache.key(0, -1));
        assertEquals(((long) 7 << 32) ^ (-3 & 0xffffffffL), LosCache.key(7, -3));
    }

    @Test
    void exhaustedBudgetCannotResurrectExpiredOrMovedRay() {
        var ray = new LosCache.Ray();
        ray.tick = 50;
        ray.result = true;
        assertEquals(Boolean.TRUE, ray.cached(53, 4, false, false));
        assertEquals(Boolean.FALSE, ray.cached(54, 4, false, false));
        assertEquals(Boolean.FALSE, ray.cached(51, 4, true, false));
        assertNull(ray.cached(54, 4, false, true), "priority or available budget requires a new cast");
    }
}
