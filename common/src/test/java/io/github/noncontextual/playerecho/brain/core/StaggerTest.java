package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StaggerTest {
    private static final int[] PERIODS = {2, 3, 4, 5, 10, 20};
    private static final UUID A = new UUID(1, 1), B = new UUID(2, 2);

    @BeforeEach void clear() {
        Stagger.reset();
    }

    /** 每个周期里各 tick 轮到的人数，最多与最少差 ≤ 1 */
    private static void assertEven(List<Integer> phases, String what) {
        for (int period : PERIODS) {
            int[] n = new int[period];
            for (int ph : phases) for (int t = 0; t < period; t++) if ((t + 1000L * period + ph) % period == 0) n[t]++;
            int lo = Integer.MAX_VALUE, hi = 0;
            for (int c : n) { lo = Math.min(lo, c); hi = Math.max(hi, c); }
            assertTrue(hi - lo <= 1, what + ": period " + period + " counts " + java.util.Arrays.toString(n));
        }
    }

    @Test void fiftySameTickSpreadOverEveryResidue() {
        List<Integer> ph = new ArrayList<>();
        for (int i = 0; i < 50; i++) ph.add(Stagger.next(A, 12345));
        assertEven(ph, "same tick");
        for (int p : ph) assertTrue(p >= 0 && p < Stagger.SPAN);
    }

    @Test void fiftyJoiningOnePerTickStillSpread() {
        // 旧相位 hash − spawnTick 在逐 tick 上线时会被出兵 tick 抵消；按组起点分配不受影响
        List<Integer> ph = new ArrayList<>();
        for (int i = 0; i < 50; i++) ph.add(Stagger.next(A, 777 + i * 3L));
        assertEven(ph, "staggered joins");
    }

    @Test void twoLeadersOneAfterAnotherEachAndTogetherSpread() {
        List<Integer> a = new ArrayList<>(), b = new ArrayList<>(), all = new ArrayList<>();
        for (int i = 0; i < 50; i++) a.add(Stagger.next(A, 100 + i));
        for (int i = 0; i < 37; i++) b.add(Stagger.next(B, 300 + i));
        all.addAll(a); all.addAll(b);
        assertEven(a, "leader A");
        assertEven(b, "leader B");
        assertEven(all, "both");
    }

    @Test void twoLeadersInterleavedEachSpreadTogetherWithinTwo() {
        List<Integer> a = new ArrayList<>(), b = new ArrayList<>();
        for (int i = 0; i < 50; i++) { a.add(Stagger.next(A, 100 + i)); b.add(Stagger.next(B, 100 + i)); }
        assertEven(a, "leader A");
        assertEven(b, "leader B");
        // 两队同时逐个上线：各自匀，合起来每个余类最多差 2（每队各多出的位置可能叠在同一余类）
        for (int period : PERIODS) {
            int[] n = new int[period];
            for (List<Integer> l : List.of(a, b)) for (int ph : l) n[Math.floorMod(-ph, period)]++;
            assertTrue(java.util.Arrays.stream(n).max().getAsInt() - java.util.Arrays.stream(n).min().getAsInt() <= 2, "period " + period);
        }
    }

    @Test void resetReproducesTheSamePhases() {
        List<Integer> first = new ArrayList<>(), second = new ArrayList<>();
        for (int i = 0; i < 20; i++) first.add(Stagger.next(null, 40 + i));
        Stagger.reset();
        for (int i = 0; i < 20; i++) second.add(Stagger.next(null, 40 + i));
        assertEquals(first, second);
    }
}
