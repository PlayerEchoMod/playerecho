package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.GateFacing;
import io.github.noncontextual.playerecho.deploy.StrikeLayouts;
import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GateFacingTest {
    @Test void eachSideAndCornerFacesIntoTheSquare() {
        assertEquals(1, GateFacing.inward(0, -20, 3));
        assertEquals(2, GateFacing.inward(20, 0, 4));
        assertEquals(3, GateFacing.inward(0, 20, 1));
        assertEquals(4, GateFacing.inward(-20, 0, 2));
        assertEquals(2, GateFacing.inward(20, 20, 1));
        assertEquals(4, GateFacing.inward(-20, -20, 3));
        assertEquals(3, GateFacing.inward(2, 20, 1));
    }

    @Test void allSquareLayoutsAndRelocatedSitesFaceInward() {
        for (int count = 1; count <= 128; count++) {
            var layout = StrikeLayouts.get("square", count, Rng.seeded(count));
            for (var site : layout.sites()) {
                inward(site.dx(), site.dz(), site.face());
                for (int[] offset : StrikeLayouts.near()) inward(site.dx() + offset[0], site.dz() + offset[2], site.face());
                for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) inward(site.dx() + dx, site.dz() + dz, site.face());
            }
        }
    }

    @Test void centeredGateRetainsDeterministicLayoutFace() {
        for (int face = 1; face <= 4; face++) assertEquals(face, GateFacing.inward(0, 0, face));
    }

    private static void inward(int dx, int dz, int nominal) {
        int face = GateFacing.inward(dx, dz, nominal);
        int frontX = face == 2 ? -1 : face == 4 ? 1 : 0;
        int frontZ = face == 1 ? 1 : face == 3 ? -1 : 0;
        // The frame is two blocks farther out; this dot product must point from it toward the center.
        long towardCenter = (-(long) dx + 2 * frontX) * frontX + (-(long) dz + 2 * frontZ) * frontZ;
        assertTrue(towardCenter > 0, "outward face at " + dx + "," + dz + ": " + face);
    }

    @Test void frontSnapsYawToTheNearestSideAndTheGateFacesBack() {
        int[][] want = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}};
        float[] yaws = {0f, 90f, 180f, -90f};
        int[] back = {3, 4, 1, 2};
        for (int i = 0; i < 4; i++) {
            int[] f = GateFacing.front(yaws[i]);
            assertEquals(want[i][0], f[0]);
            assertEquals(want[i][1], f[1]);
            // 门在人前方，出口朝回人：inward 指向中心（人）
            assertEquals(back[i], GateFacing.inward(f[0], f[1], 1));
        }
        assertEquals(0, GateFacing.front(30f)[0]);
        assertEquals(-1, GateFacing.front(60f)[0]);
    }
}
