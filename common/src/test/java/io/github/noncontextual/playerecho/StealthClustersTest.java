package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.StealthSites;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-SCALE-STEALTH-1 ①：隐身投送落点簇的几何（horn_deployment §19） */
class StealthClustersTest {
    private static int discColumns(boolean skipCentre) {
        int r = FactionDefs.SITE_RADIUS, n = 0;
        for (int x = -r; x <= r; x++)
            for (int z = -r; z <= r; z++)
                if (x * x + z * z <= r * r && !(skipCentre && Math.max(Math.abs(x), Math.abs(z)) < 2)) n++;
        return n;
    }

    @Test
    void clustersNeverShareAColumn() {
        var all = new java.util.ArrayList<int[]>(StealthSites.CLUSTERS);
        all.add(new int[]{0, 0});
        assertEquals(24, StealthSites.CLUSTERS.size());
        int min = 2 * FactionDefs.SITE_RADIUS + 1;
        for (int i = 0; i < all.size(); i++)
            for (int j = i + 1; j < all.size(); j++) {
                int dx = all.get(i)[0] - all.get(j)[0], dz = all.get(i)[1] - all.get(j)[1];
                assertTrue(dx * dx + dz * dz >= min * min, "clusters " + i + " / " + j + " overlap");
            }
    }

    @Test
    void nearestClustersFirst() {
        int prevRing = 0, prevDist = 0;
        for (int[] c : StealthSites.CLUSTERS) {
            int ring = Math.max(Math.abs(c[0]), Math.abs(c[1])), dist = c[0] * c[0] + c[1] * c[1];
            assertTrue(ring > prevRing || ring == prevRing && dist >= prevDist, "order");
            prevRing = ring; prevDist = dist;
        }
    }

    @Test
    void sevenHundredFitOnFlatGround() {
        assertEquals(441, discColumns(false));
        assertEquals(432, discColumns(true), "find() starts at ring 2: the centre 3 x 3 is skipped");
        assertTrue(discColumns(true) + 8 * discColumns(false) >= 700);
        assertTrue(discColumns(true) + discColumns(false) >= 700, "two clusters already hold 700 on flat ground");
    }
}
