package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.PearlScatter;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Elenisil pearl_orbital 的爆开（design/pearl_crew.md §7、design/mob_orbital.md §4；AC-SCATTER-1） */
class PearlScatterTest {
    @Test void bandsSplitTheCountTwoHundredToFiftyToTwentyFive() {
        int[] n = new int[3];
        for (int i = 0; i < 275; i++) n[PearlScatter.band(i, 275)]++;
        assertArrayEquals(new int[]{200, 50, 25}, n, "his own 275 pearls");
        n = new int[3];
        for (int i = 0; i < 32; i++) n[PearlScatter.band(i, 32)]++;
        assertArrayEquals(new int[]{23, 6, 3}, n, "32 = round(32*8/11), round(32*10/11) - 23, rest");
        assertEquals(0, PearlScatter.band(0, 1), "a single pearl takes the first band");
        for (int count : new int[]{1, 2, 3, 11, 100, 6250}) {
            int last = 0;
            for (int i = 0; i < count; i++) {
                int b = PearlScatter.band(i, count);
                assertTrue(b >= last, "bands are contiguous");
                last = b;
            }
        }
    }

    @Test void everyVelocityIsTheTntPushFromHalfABlockAheadAtTheBandPitch() {
        Random r = new Random(7);
        for (int count : new int[]{1, 32, 275, 1000}) for (int i = 0; i < count; i++) {
            var v = PearlScatter.velocity(i, count, r::nextInt);
            assertEquals(0.9375, v.length(), 1e-12, "(1 - 0.5/8) x exposure 1");
            assertTrue(v.y() < 0, "downward");
            int[] band = PearlScatter.PITCH[PearlScatter.band(i, count)];
            double down = angle(v), lo = angle(PearlScatter.push(0, band[0])), hi = angle(PearlScatter.push(0, band[1]));
            assertTrue(down >= lo - 1e-9 && down <= hi + 1e-9, "push angle " + down + " within band " + lo + "-" + hi);
        }
        assertEquals(27.9, angle(PearlScatter.push(0, 50)), 0.1, "his 50 degree pitch, 0.5 ahead + eye 0.2125: pushed about 27.9 degrees down");
        assertEquals(88.3, angle(PearlScatter.push(0, 89)), 0.1);
    }

    @Test void yawIsUniformOverTheFullCircle() {
        Random r = new Random(11);
        int[] sectors = new int[12];
        double sumX = 0, sumZ = 0;
        int count = 12000;
        for (int i = 0; i < count; i++) {
            var v = PearlScatter.velocity(i, count, r::nextInt);
            double a = Math.atan2(v.z(), v.x());
            if (a < 0) a += 2 * Math.PI;
            sectors[Math.min(11, (int) (a / (2 * Math.PI) * 12))]++;
            sumX += v.x() / v.horizontalLength();
            sumZ += v.z() / v.horizontalLength();
        }
        for (int n : sectors) assertTrue(Math.abs(n - 1000) < 120, "30-degree sector population " + n);
        assertTrue(Math.hypot(sumX, sumZ) / count < .03, "no preferred direction");
    }

    private static double angle(io.github.noncontextual.playerecho.brain.core.Vec3 v) {
        return Math.toDegrees(Math.atan2(-v.y(), v.horizontalLength()));
    }
}
