package io.github.noncontextual.playerecho.world;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** FireSpreadNear 与原版 isAnyNonSpectatorWithin 逐次同结果（作者 11-17「岩浆判定卡死」） */
class FireSpreadNearTest {
    static final class P { double x, y, z; boolean spec; P(double x, double y, double z) { this.x = x; this.y = y; this.z = z; } }

    static final FireSpreadNear.View<P> VIEW = new FireSpreadNear.View<>() {
        public double x(P p) { return p.x; } public double y(P p) { return p.y; } public double z(P p) { return p.z; } public boolean spectator(P p) { return p.spec; }
    };

    /** 原版：全部玩家里有一名非旁观者到 Vec3d(pos) 的距离 &lt; r */
    static boolean vanilla(Set<P> players, int x, int y, int z, int r) {
        for (P p : players) {
            if (p.spec) continue;
            double dx = p.x - x, dy = p.y - y, dz = p.z - z;
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) < r) return true;
        }
        return false;
    }

    @Test void sameAnswerAsVanillaUnderMovementTeleportsJoinsAndSpectators() {
        for (long seed = 1; seed <= 6; seed++) {
            Random rng = new Random(seed);
            Set<P> players = new LinkedHashSet<>();
            for (int i = 0; i < 60; i++) players.add(new P(rng.nextGaussian() * 150, 30 + rng.nextInt(60), rng.nextGaussian() * 150));
            var fast = new FireSpreadNear<>(VIEW);
            int checks = 0, trues = 0;
            for (long tick = 0; tick < 400; tick++) {
                for (P p : players) {
                    double speed = rng.nextDouble() < 0.1 ? 3 : 0.3;   // 一成人鞘翅速度
                    p.x += rng.nextGaussian() * speed; p.z += rng.nextGaussian() * speed; p.y += rng.nextGaussian() * 0.2;
                    if (rng.nextDouble() < 0.002) { p.x = rng.nextGaussian() * 400; p.z = rng.nextGaussian() * 400; }   // 传送
                    if (rng.nextDouble() < 0.002) p.spec = !p.spec;
                }
                if (rng.nextDouble() < 0.02) players.add(new P(rng.nextGaussian() * 300, 40, rng.nextGaussian() * 300));
                if (rng.nextDouble() < 0.02 && !players.isEmpty()) players.remove(new ArrayList<>(players).get(rng.nextInt(players.size())));
                int r = tick < 300 ? 128 : 48;   // 规则中途改小
                for (int q = 0; q < 300; q++) {
                    // 随机刻多落在同一批区块：从 40 × 40 区块里抽
                    int x = (rng.nextInt(40) - 20) * 16 + rng.nextInt(16), z = (rng.nextInt(40) - 20) * 16 + rng.nextInt(16), y = rng.nextInt(128);
                    boolean want = vanilla(players, x, y, z, r);
                    assertEquals(want, fast.anyWithin(players, x, y, z, r, tick), "seed " + seed + " tick " + tick + " at " + x + "," + y + "," + z);
                    checks++; if (want) trues++;
                }
            }
            System.out.printf("[fireSpread] seed=%d checks=%d true=%d fastFalse=%d fastTrue=%d full=%d%n", seed, checks, trues, fast.fastFalse, fast.fastTrue, fast.full);
            assertTrue(trues > 0 && trues < checks, "both answers occur");
        }
    }

    /** 11-17 那种局面：100 名兵挤在一个平台上、平台周围 r 外的区块在随机刻——原版每次看完 100 名，快路只在第一次看 */
    @Test void farRingAroundAStagingPlatformScansOnlyOnce() {
        Set<P> players = new LinkedHashSet<>();
        Random rng = new Random(7);
        for (int i = 0; i < 100; i++) players.add(new P(rng.nextDouble() * 20, 201, rng.nextDouble() * 20));
        var fast = new FireSpreadNear<>(VIEW);
        int queries = 0;
        List<int[]> ring = new ArrayList<>();
        for (int cx = -12; cx <= 12; cx++) for (int cz = -12; cz <= 12; cz++) if (Math.hypot(cx * 16, cz * 16) > 180) ring.add(new int[]{cx, cz});
        for (long tick = 0; tick < 200; tick++) {
            for (P p : players) { p.x += rng.nextGaussian() * 0.05; p.z += rng.nextGaussian() * 0.05; }
            for (int[] c : ring) for (int k = 0; k < 6; k++) {
                int x = c[0] * 16 + rng.nextInt(16), z = c[1] * 16 + rng.nextInt(16), y = 20 + rng.nextInt(12);
                assertFalse(fast.anyWithin(players, x, y, z, 128, tick));
                queries++;
            }
        }
        assertEquals(ring.size(), fast.full, "one full scan per ring chunk, then the cached proof holds while the soldiers stand: " + fast.full + " of " + queries);
    }
}
