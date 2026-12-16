package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.PortalFollow;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-PORTAL-1 单元：出发延迟按档（档 3 窄而短）、同一扇门的出发 tick 两两不同 */
class PortalFollowTest {
    private static long[] draws(double tier) {
        Random r = new Random(7);
        long[] d = new long[2000];
        for (int i = 0; i < d.length; i++) d[i] = PortalFollow.delay(tier, 1.0, r);
        Arrays.sort(d);
        return d;
    }

    @Test
    void ac_portal_1_tier3DelayIsShortAndNarrow() {
        long[] t3 = draws(3), t2 = draws(2), t1 = draws(1);
        long m3 = t3[1000], m2 = t2[1000], m1 = t1[1000];
        long w3 = t3[1800] - t3[200], w2 = t2[1800] - t2[200];
        assertTrue(m3 < m2 && m2 < m1, "中位 " + m3 + " / " + m2 + " / " + m1);
        assertTrue(w3 < w2, "p10–p90 宽 档 3 " + w3 + " 档 2 " + w2); // PORTALFAST1213
        assertTrue(m1 <= 12, "档 1 中位 " + m1 + " tick（PORTALFAST1213 档基值 10）");
        assertTrue(t3[0] >= 1, "至少 1 tick");
    }

    @Test
    void ac_portal_1_departuresNeverShareATick() {
        Set<Long> taken = new HashSet<>();
        Set<Long> got = new HashSet<>();
        for (int i = 0; i < 20; i++) assertTrue(got.add(PortalFollow.distinct(taken, 100 + i / 4)));
        assertEquals(20, got.size());
    }
}
