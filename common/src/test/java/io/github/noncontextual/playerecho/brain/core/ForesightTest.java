package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** DRIFT1228 */
class ForesightTest {
    /** 闭式和按分布抽样数出来的一样 */
    @Test void theChanceIsTheShareOfPlacesHeMayBeIn() {
        var rng = Rng.seeded(3);
        for (double[] c : new double[][]{{3, 0, 1}, {3, 0, 6}, {3, 2, 2}, {3, 5, 2}, {5, 3, 4}}) {
            int in = 0, n = 40000;
            for (int i = 0; i < n; i++) {
                double u = rng.nextDouble(), r = c[2] * Math.sqrt(u / (1 - u)), a = 2 * Math.PI * rng.nextDouble();
                if (Math.hypot(r * Math.cos(a) - c[1], r * Math.sin(a)) < c[0]) in++;
            }
            assertEquals(in / (double) n, Foresight.odds(c[0], c[1], c[2]), 0.01, c[0] + " " + c[1] + " " + c[2]);
        }
    }

    /** 推得再远也不会停在一半：等得够久，他哪都可能去 */
    @Test void waitingLongEnoughHeCouldBeAnywhere() {
        var still = foe(0, false);
        double last = 1;
        for (int ticks = 1; ticks <= 400; ticks += 7) {
            double sure = Foresight.odds(3, 0, Foresight.drift(still) * ticks);
            assertTrue(sure <= last);
            last = sure;
        }
        assertTrue(last < 0.02, "" + last);
    }

    /** 跑得越快越难猜；同样的速度，差得越远越难 */
    @Test void aFastManIsHarderToCall() {
        assertTrue(Foresight.drift(foe(0.28, false)) > Foresight.drift(foe(0.05, false)));
        assertTrue(Foresight.drift(foe(1.2, true)) > 3 * Foresight.drift(foe(0.28, false)));
        assertTrue(Foresight.drift(foe(0.05, true)) > Foresight.drift(foe(0.05, false)));
        for (double spread : new double[]{0.5, 2, 6})
            for (double miss = 0; miss < 12; miss++)
                assertTrue(Foresight.odds(3, miss + 1, spread) < Foresight.odds(3, miss, spread));
    }

    /** 隔得久了，他现在站着还是飞着都不算数，看他平时多快 */
    @Test void laterOnlyHisUsualSpeedCounts() {
        var still = foe(0, false);
        var flying = foe(0.9, false);
        assertTrue(Foresight.drift(flying, 40) < 0.4 * Foresight.drift(flying), "" + Foresight.drift(flying, 40));
        still.usualSpeed = flying.usualSpeed = 0.5;
        assertTrue(Foresight.drift(still, 40) > 1.8 * Foresight.drift(still));
        assertEquals(Foresight.drift(still, 200), Foresight.drift(flying, 200), 0.01);
    }

    /** 平时总在天上的人，过一会儿多半又上去了；一直站在地上的不会。数字是矛锤机器人对打里量到的 */
    @Test void aManWhoIsUsuallyAloftWillBeUpAgain() {
        var e = foe(0.1, false);
        assertEquals(0, Foresight.climbs(e, 3, 40));
        e.usualAloft = 0.68;
        e.usualHeight = 13.1;
        double[][] seen = {{10, 0.13}, {20, 0.28}, {30, 0.37}, {40, 0.42}, {60, 0.48}};
        for (double[] m : seen) assertEquals(m[1], Foresight.climbs(e, 3, m[0]), 0.08, m[0] + " tick");
        assertTrue(Foresight.climbs(e, 20, 40) < Foresight.climbs(e, 3, 40) / 2, "很少飞到 20 格以上");
    }

    private static Snapshot.EnemyView foe(double speed, boolean gliding) {
        var e = new Snapshot.EnemyView();
        e.visible = e.onGround = !gliding;
        e.gliding = gliding;
        e.estVel = new Vec3(speed, 0, 0);
        return e;
    }
}
