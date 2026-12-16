package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** relay_follow.md §2b：四层分层、迟滞、启用条件、中继人选择 */
class RelayTiersTest {
    static final double[] D = {40, 42, 50, 52, 60, 62, 70, 72};

    static UUID id(int i) {
        return new UUID(0, i);
    }

    static List<RelayTiers.Unit> units(double[] d, int[] old) {
        List<RelayTiers.Unit> out = new ArrayList<>();
        for (int i = 0; i < d.length; i++) out.add(new RelayTiers.Unit(id(i), d[i], old == null ? 0 : old[i]));
        return out;
    }

    @Test
    void eightUnitsSplitIntoFourTiersOfTwo() {
        Map<UUID, Integer> t = RelayTiers.tiers(units(D, null));
        int[] want = {1, 1, 2, 2, 3, 3, 4, 4};
        for (int i = 0; i < D.length; i++) assertEquals(want[i], t.get(id(i)), "unit " + i);
    }

    @Test
    void crossingABoundaryByLessThanHysteresisKeepsTheTier() {
        int[] old = {1, 1, 2, 2, 3, 3, 4, 4};
        // 1 号从 42 退到 51：排名进了第 2 层，但只越过边界 (50 + 51) / 2 半格；2 号排名进第 1 层，也没越过 4 格
        double[] d = D.clone();
        d[1] = 51;
        Map<UUID, Integer> t = RelayTiers.tiers(units(d, old));
        assertEquals(1, t.get(id(1)));
        assertEquals(2, t.get(id(2)));
        // 退到 58：越过边界 (50 + 52) / 2 = 51 七格，换到第 2 层
        d[1] = 58;
        t = RelayTiers.tiers(units(d, old));
        assertEquals(2, t.get(id(1)));
        assertEquals(2, t.get(id(2)), "50 is not 4 blocks inside the boundary at 51");
    }

    @Test
    void fewerThanMinOrNotFarIsNotEnabled() {
        Map<UUID, Integer> t = RelayTiers.tiers(units(new double[]{40, 42, 50, 52, 60, 62, 70}, null));
        for (int v : t.values()) assertEquals(0, v);
        assertFalse(RelayTiers.enabled(7, 100));
        assertFalse(RelayTiers.enabled(8, 32));
        assertTrue(RelayTiers.enabled(8, 32.5));
    }

    @Test
    void relayFallsBackToEarlierTiersThenNull() {
        UUID a = id(10), b = id(11), c = id(12), d = id(13);
        List<RelayTiers.Candidate> cands = List.of(
                new RelayTiers.Candidate(a, 3, 5, false),
                new RelayTiers.Candidate(b, 2, 20, true),
                new RelayTiers.Candidate(c, 2, 10, true),
                new RelayTiers.Candidate(d, 1, 3, true));
        assertEquals(c, RelayTiers.pickRelay(4, cands), "tier 3 has no eligible unit: nearest eligible in tier 2");
        assertEquals(d, RelayTiers.pickRelay(2, cands));
        assertNull(RelayTiers.pickRelay(1, cands));
        assertNull(RelayTiers.pickRelay(4, List.of(new RelayTiers.Candidate(a, 3, 5, false), new RelayTiers.Candidate(d, 1, 3, false))));
    }
}
