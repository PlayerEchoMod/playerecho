package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.brain.core.BlastCost;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** tnt_friendly_avoid_1210 §2：落点效用（友方密度代价）、换点、推迟 */
class BombardAimTest {
    /** 喷口在目标正上方 20 格偏 3 格，自动初速度 */
    private static BombardAim.Choice at(double[] xyz, int[] side, int n, int waited) {
        return BombardAim.choose(3, 20, 0, 0, 0, 0, true, 0, 10, xyz, side, n, waited);
    }

    private static double[] ring(int friends, double r, double[] enemy) {
        double[] xyz = new double[3 * (friends + enemy.length / 3)];
        for (int i = 0; i < friends; i++) {
            double a = i * 2 * Math.PI / Math.max(1, friends);
            xyz[3 * i] = r * Math.cos(a);
            xyz[3 * i + 2] = r * Math.sin(a);
        }
        System.arraycopy(enemy, 0, xyz, 3 * friends, enemy.length);
        return xyz;
    }

    private static int[] sides(int friends, int enemies) {
        int[] s = new int[friends + enemies];
        for (int i = 0; i < friends; i++) s[i] = -1;
        for (int i = friends; i < s.length; i++) s[i] = 1;
        return s;
    }

    @Test void nobodyAroundFiresAtTheTarget() {
        var c = at(new double[0], new int[0], 0, 0);
        assertTrue(c.fire());
        assertEquals(0, c.index());
        assertEquals(0, Math.hypot(c.aimX(), c.aimZ()), 1e-9);
    }

    @Test void costGrowsMonotonicallyWithFriendlyDensity() {
        double prev = Double.POSITIVE_INFINITY;
        for (int f = 0; f <= 12; f++) {
            double[] xyz = ring(f, 1.5, new double[]{0, 0, 0});
            double v = BlastCost.net(0, 0, 0, 6, 0, xyz, sides(f, 1), f + 1);
            assertTrue(v < prev || f == 0, "net at the target falls with every friend: " + f + " -> " + v);
            prev = v;
        }
    }

    @Test void bestValueNeverRisesWithMoreFriendsNearTheTarget() {
        double prev = Double.POSITIVE_INFINITY;
        for (int f = 0; f <= 10; f++) {
            double[] xyz = ring(f, 2, new double[]{0, 0, 0});
            double v = at(xyz, sides(f, 1), f + 1, 0).value();
            assertTrue(v <= prev + 1e-9, f + " friends: " + v + " > " + prev);
            prev = v;
        }
    }

    @Test void friendsOnTheTargetMoveTheAimTowardEnemiesAway() {
        // 门高 8 格；2 名自己人在目标 1.5 格；4 名敌人在目标东 9 格
        double[] enemies = {9, 0, 0, 9.5, 0, 0.5, 9, 0, -0.5, 8.5, 0, 0};
        double[] xyz = ring(2, 1.5, enemies);
        var c = BombardAim.choose(3, 8, 0, 0, 0, 0, true, 0, 10, xyz, sides(2, 4), 6, 0);
        assertTrue(c.fire());
        assertNotEquals(0, c.index(), "aim leaves the friendly crowd");
        assertTrue(c.landX() > 2, "lands toward the enemies: " + c.landX());
    }

    @Test void friendsAloneOnTheTargetHoldThenDrop() {
        double[] xyz = ring(6, 1, new double[0]);
        var now = at(xyz, sides(6, 0), 6, 0);
        assertFalse(now.fire(), "held while friends sit on every candidate landing");
        assertFalse(now.drop());
        var late = at(xyz, sides(6, 0), 6, BombardAim.HOLD_MAX);
        assertTrue(late.drop() || late.fire());
    }

    @Test void enemiesOnlyStillFireAtTheTarget() {
        double[] enemies = {0, 0, 0, 1, 0, 0};
        var c = at(enemies, new int[]{1, 1}, 2, 0);
        assertTrue(c.fire());
        assertTrue(c.value() > 0);
    }

    @Test void holdCostIsLinearInWaitedTicks() {
        assertEquals(0, BombardAim.holdValue(0), 1e-12);
        assertEquals(-BombardAim.HOLD_COST * 50, BombardAim.holdValue(50), 1e-12);
    }

    /** §3：爆炸物的感知与反应不按敌我过滤（防回潮） */
    @Test void explosivePerceptionHasNoFriendFoeFilter() throws Exception {
        for (String f : new String[]{"brain/perception/ExplosiveIndex.java", "brain/skill/reflex/BlastDefence.java"}) {
            String code = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/" + f));
            for (String word : new String[]{"hostile", "friendly(", "Relations", "isOurs", "Hostility"})
                assertFalse(code.contains(word), f + " must not filter explosives by side: " + word);
        }
    }
}
