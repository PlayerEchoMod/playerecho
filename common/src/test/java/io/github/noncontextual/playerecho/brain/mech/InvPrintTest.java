package io.github.noncontextual.playerecho.brain.mech;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** S1 背包指纹的比较核（snapshot_on_demand.md S1）：任一输入变了代数必 +1，全不变代数不动；真物品与组件写次数的接线见 GameTest snap_inv_print */
class InvPrintTest {
    private static final int N = InvPrint.slots();

    @Test
    void sameInputsKeepGenerationAnyChangeBumpsIt() {
        Object[] r = new Object[N];
        int[] c = new int[N], w = new int[N];
        for (int i = 0; i < N; i++) { r[i] = new Object(); c[i] = 1; w[i] = 0; }
        InvPrint ip = new InvPrint();
        long g = ip.step(r, c, w, 0, 20, 0);
        assertEquals(1, g, "first observation is a new generation");
        assertEquals(g, ip.step(r.clone(), c.clone(), w.clone(), 0, 20, 0));
        Random rnd = new Random(7);
        int bumps = 0;
        for (int k = 0; k < 20000; k++) {
            Object[] r2 = r.clone();
            int[] c2 = c.clone(), w2 = w.clone();
            int sel = 0, food = 20, ep = 0;
            int what = rnd.nextInt(7), i = rnd.nextInt(N);
            switch (what) {
                case 0 -> r2[i] = new Object();
                case 1 -> c2[i]++;
                case 2 -> w2[i]++;
                case 3 -> sel = 1 + rnd.nextInt(8);
                case 4 -> food = rnd.nextInt(20);
                case 5 -> ep = 1;
                default -> { }
            }
            long before = ip.step(r, c, w, 0, 20, 0);
            long after = ip.step(r2, c2, w2, sel, food, ep);
            if (what == 6) assertEquals(before, after, "nothing changed");
            else { assertEquals(before + 1, after, "change kind " + what); bumps++; }
        }
        assertTrue(bumps > 15000);
    }

    @Test
    void unknownWriteCounterNeverCaches() {
        Object[] r = new Object[N];
        int[] c = new int[N], w = new int[N];
        for (int i = 0; i < N; i++) r[i] = new Object();
        w[3] = -1;
        InvPrint ip = new InvPrint();
        long a = ip.step(r, c, w, 0, 20, 0), b = ip.step(r, c, w, 0, 20, 0);
        assertNotEquals(a, b);
    }
}
