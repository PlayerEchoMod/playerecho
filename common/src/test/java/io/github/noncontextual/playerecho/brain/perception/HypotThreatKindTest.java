package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.Hypot;
import io.github.noncontextual.playerecho.brain.core.HypotTest;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** P4c #1：SnapshotBuilder.threatKind 走 Hypot.gt 后与改前（原样抄在这里）逐次相同，开关开 / 关各比一遍 */
class HypotThreatKindTest {
    /** 改前 threatKind（SnapshotBuilder.java，THREAT_MAX = 3、GROUND_MAX = 3、GROUND_RADIUS = 6） */
    static int oldThreatKind(WorldTape.Frame f, double px, double py, double pz, int threats, int grounds) {
        boolean high = f.y - py >= 2;
        if (high ? !("mace".equals(f.mainClass) || f.gliding) || threats >= 3
                : !"mace".equals(f.mainClass) || Math.hypot(f.x - px, f.z - pz) > 6 || grounds >= 3) return 0;
        return high ? 1 : 2;
    }

    @Test
    void airborneThreatUsesBothBodies() {
        var f = new WorldTape.Frame();
        f.y = 60;
        f.mainClass = "mace";
        assertEquals(1, SnapshotBuilder.threatKind(f, 0, 64, 0, 0, 3, true, false));
        assertEquals(2, SnapshotBuilder.threatKind(f, 0, 64, 0, 0, 0, false, false));
        assertEquals(0, SnapshotBuilder.threatKind(f, 0, 64, 0, 3, 0, true, false));
        f.mainClass = "sword";
        assertEquals(1, SnapshotBuilder.threatKind(f, 0, 64, 0, 0, 0, true, true));
        f.onGround = true;
        assertEquals(0, SnapshotBuilder.threatKind(f, 0, 64, 0, 0, 0, true, true));
    }

    @Test
    void threatKindMatchesTheOldFormula() {
        boolean was = Hypot.on;
        Random rnd = new Random(0x4c2L);
        try {
            for (int i = 0; i < 200_000; i++) {
                WorldTape.Frame f = new WorldTape.Frame();
                boolean origin = rnd.nextBoolean();
                double px = origin ? 0 : rnd.nextGaussian() * 1000, py = rnd.nextGaussian() * 50, pz = origin ? 0 : rnd.nextGaussian() * 1000;
                double[] d = HypotTest.sample(rnd, 6);
                f.x = px + d[0];
                f.z = pz + d[1];
                f.y = py + (rnd.nextInt(3) == 0 ? 2 + rnd.nextDouble() * 5 : rnd.nextDouble() * 2.5 - 0.5);
                f.mainClass = rnd.nextInt(5) == 0 ? "sword" : rnd.nextInt(8) == 0 ? null : "mace";
                f.gliding = rnd.nextBoolean();
                int threats = rnd.nextInt(5), grounds = rnd.nextInt(5);
                int want = oldThreatKind(f, px, py, pz, threats, grounds);
                Hypot.on = true;
                assertEquals(want, SnapshotBuilder.threatKind(f, px, py, pz, threats, grounds));
                Hypot.on = false;
                assertEquals(want, SnapshotBuilder.threatKind(f, px, py, pz, threats, grounds));
            }
        } finally {
            Hypot.on = was;
        }
    }

}
