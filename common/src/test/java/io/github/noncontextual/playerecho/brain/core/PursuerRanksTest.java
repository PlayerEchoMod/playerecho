package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** R1126 H7 同目标人数饱和（docs/waves/R1126.md H7） */
class PursuerRanksTest {
    private static final UUID ARMY = new UUID(1, 1), OTHER = new UUID(2, 2);

    @Test
    void gainFallsWithEachEarlierPursuerAndNeverRises() {
        double last = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 40; k++) {
            double g = PursuerRanks.gain(k, 4);
            assertTrue(g < last && g > 0, "k=" + k);
            last = g;
        }
        assertEquals(1, PursuerRanks.gain(0, 4), 1e-12);
        assertEquals(Math.exp(-1), PursuerRanks.gain(4, 4), 1e-12);
    }

    @Test
    void worthComparesTheGainWithStayingAndAWiderHalfLetsMoreJoin() {
        // half 2, stay 0.3：前面 0–2 人值得（e^-1 = 0.37），3 人不值（e^-1.5 = 0.22）
        assertTrue(PursuerRanks.worth(2, 2, 0.3));
        assertFalse(PursuerRanks.worth(3, 2, 0.3));
        int narrow = 0, wide = 0;
        for (int k = 0; k < 100; k++) {
            if (PursuerRanks.worth(k, 2, 0.15)) narrow++;
            if (PursuerRanks.worth(k, 6, 0.15)) wide++;
        }
        assertTrue(wide > narrow, narrow + " vs " + wide);
    }

    @Test
    void playerTargetsAreNeverSaturatedButMobsAre() {
        // 作者 11-26「只对生物饱和」
        for (int k = 0; k < 300; k++) assertTrue(PursuerRanks.worth(true, k, 2, 0.3), "player k=" + k);
        assertTrue(PursuerRanks.worth(false, 2, 2, 0.3));
        assertFalse(PursuerRanks.worth(false, 3, 2, 0.3));
    }

    @Test
    void ranksFollowEntryTickThenUnitAndExcludeSelf() {
        var r = new PursuerRanks();
        List<UUID> units = new ArrayList<>();
        for (int i = 0; i < 5; i++) units.add(new UUID(0, 10 + i));
        // 都在 tick 100 开始追目标 7；名次表读上一 tick 为止的登记
        for (UUID u : units) r.mark(u, ARMY, "w", 7, 100, 100);
        for (int i = 0; i < 5; i++) assertEquals(i, r.ahead(units.get(i), ARMY, "w", 7, 100, 101));
        // 新来的兵此刻加入：前面 5 人
        assertEquals(5, r.ahead(new UUID(0, 1), ARMY, "w", 7, 101, 101));
        // 别的军、别的世界、别的目标不算
        assertEquals(0, r.ahead(new UUID(0, 1), OTHER, "w", 7, 101, 101));
        assertEquals(0, r.ahead(new UUID(0, 1), ARMY, "nether", 7, 101, 101));
        assertEquals(0, r.ahead(new UUID(0, 1), ARMY, "w", 8, 101, 101));
    }

    @Test
    void droppingOrGoingStaleFreesTheRank() {
        var r = new PursuerRanks();
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);
        r.mark(a, ARMY, "w", 7, 10, 10);
        r.mark(b, ARMY, "w", 7, 11, 11);
        r.mark(c, ARMY, "w", 7, 12, 12);
        assertEquals(2, r.ahead(c, ARMY, "w", 7, 12, 13));
        r.mark(a, ARMY, "w", -1, 0, 13);
        assertEquals(1, r.ahead(c, ARMY, "w", 7, 12, 14));
        // b 不再登记，过 STALE 后不算
        r.mark(c, ARMY, "w", 7, 12, 14 + PursuerRanks.STALE);
        assertEquals(0, r.ahead(c, ARMY, "w", 7, 12, 15 + PursuerRanks.STALE));
    }

    @Test
    void indexIsBuiltOncePerTickNotPerQuery() {
        var r = new PursuerRanks();
        for (int i = 0; i < 300; i++) r.mark(new UUID(0, i), ARMY, "w", i % 3, 5, 5);
        for (int i = 0; i < 300; i++) r.ahead(new UUID(0, i), ARMY, "w", i % 3, 5, 6);
        assertEquals(1, r.rebuilds());
        assertEquals(300, r.queries());
    }
}
