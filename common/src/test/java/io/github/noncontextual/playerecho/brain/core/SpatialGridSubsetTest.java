package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S6（docs/design/snapshot_on_demand.md）的前提：把同一批条目按收录次序挑一个子集另建网格，任何查询给出的序列
 * = 原网格同一查询的序列去掉不在子集里的条目（次序不变）。查询次序只由格子坐标与格内收录次序决定，与哪些格有人、走稠密还是稀疏分支无关
 */
class SpatialGridSubsetTest {
    @Test
    void subsetGridQueriesAreTheFilteredFullSequence() {
        Random r = new Random(5);
        long compared = 0;
        int sparse = 0, dense = 0;
        for (int round = 0; round < 3000; round++) {
            int n = r.nextInt(250);
            double spread = r.nextBoolean() ? 40 : 400;
            SpatialGrid full = new SpatialGrid(), sub = new SpatialGrid();
            int teams = 1 + r.nextInt(3);
            int[] team = new int[n];
            for (int i = 0; i < n; i++) {
                double x = (r.nextDouble() - 0.5) * spread, y = 60 + r.nextDouble() * 20, z = (r.nextDouble() - 0.5) * spread;
                team[i] = r.nextInt(teams);
                full.add(i, x, y, z, i);
                if (team[i] != 0) sub.add(i, x, y, z, i);
            }
            for (int q = 0; q < 20; q++) {
                double x = (r.nextDouble() - 0.5) * spread, y = 70, z = (r.nextDouble() - 0.5) * spread, rad = r.nextDouble() * 64;
                List<Integer> a = new ArrayList<>(), b = new ArrayList<>();
                full.<Integer>query(x, y, z, rad, e -> { if (team[e.ref()] != 0) a.add(e.ref()); });
                sub.<Integer>query(x, y, z, rad, e -> b.add(e.ref()));
                assertEquals(a, b);
                compared += a.size();
                if (rad > 30) dense++; else sparse++;
            }
        }
        assertTrue(compared > 100000 && sparse > 1000 && dense > 1000);
    }
}
