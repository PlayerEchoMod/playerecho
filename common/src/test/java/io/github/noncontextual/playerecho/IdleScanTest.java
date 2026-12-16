package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.IdleScan;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/** S2：距离只算一遍的下标排序与改前 List.sort(comparingDouble(...)) 次序逐个相同（含相等距离、0、很近的值） */
class IdleScanTest {
    @Test
    void stableOrderMatchesListSort() {
        Random r = new Random(11);
        int checked = 0;
        for (int round = 0; round < 20000; round++) {
            int n = r.nextInt(70);
            double[] key = new double[n];
            for (int i = 0; i < n; i++) {
                int kind = r.nextInt(4);
                key[i] = kind == 0 ? Math.sqrt(r.nextInt(5)) : kind == 1 ? 0.0 : kind == 2 ? Math.nextUp(key[Math.max(0, i - 1)]) : r.nextDouble() * 8.5;
            }
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < n; i++) idx.add(i);
            idx.sort(Comparator.comparingDouble(i -> key[i]));
            int[] expect = idx.stream().mapToInt(Integer::intValue).toArray();
            assertArrayEquals(expect, IdleScan.stableOrder(key, n, new int[n]), "round " + round);
            checked += n;
        }
        org.junit.jupiter.api.Assertions.assertTrue(checked > 500000);
    }
}
