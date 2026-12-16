package io.github.noncontextual.playerecho.brain.perception;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P3a #1：threats 先看帧、再判敌我。改前 / 改后的扫描在随机输入上收进同样的人（同序、同截断），录像带的登记与续期也相同；
 * 世界一侧用一个小模型代替：已登记的人、各自最近一次被读的 tick
 */
class ThreatScreenTest {
    private static final long TICK = 1000;

    private static final class Cand {
        int id;
        WorldTape.Frame frame;
        boolean enemy, registered;
        long lastRead;
    }

    /** 录像带模型：at 登记并续期，peek 只在已登记且本 tick 读过时给帧 */
    private static final class Tape {
        final Set<Integer> registered = new HashSet<>();
        final Map<Integer, Long> lastRead = new HashMap<>();

        Tape(List<Cand> cs) {
            for (Cand c : cs) if (c.registered) {
                registered.add(c.id);
                lastRead.put(c.id, c.lastRead);
            }
        }

        WorldTape.Frame at(Cand c) {
            registered.add(c.id);
            lastRead.put(c.id, TICK);
            return c.frame;
        }

        WorldTape.Frame peek(Cand c) {
            return registered.contains(c.id) && lastRead.get(c.id) == TICK ? c.frame : null;
        }
    }

    private static final int MAX = 3;

    private static void threat(Tape tape, Cand c, List<Integer> high, List<Integer> ground) {
        int k = SnapshotBuilder.threatKind(tape.at(c), 0, 64, 0, high.size(), ground.size());
        if (k == 1) high.add(c.id);
        else if (k == 2) ground.add(c.id);
    }

    @Test
    void sameThreatsAndSameTapeSideEffectsOnRandomCrowds() {
        Random r = new Random(1);
        int skippedTests = 0;
        for (int round = 0; round < 3000; round++) {
            List<Cand> cs = new ArrayList<>();
            int n = r.nextInt(60);
            for (int i = 0; i < n; i++) {
                Cand c = new Cand();
                c.id = i;
                WorldTape.Frame f = new WorldTape.Frame();
                f.tick = TICK - 2;
                f.x = r.nextGaussian() * 8;
                f.z = r.nextGaussian() * 8;
                f.y = 64 + (r.nextInt(3) == 0 ? r.nextDouble() * 6 : r.nextDouble() * 2.5 - 0.5);
                f.mainClass = switch (r.nextInt(5)) {
                    case 0, 1 -> "mace";
                    case 2 -> "sword";
                    case 3 -> null;
                    default -> "axe";
                };
                f.gliding = r.nextInt(6) == 0;
                c.frame = f;
                c.enemy = r.nextBoolean();
                c.registered = r.nextInt(4) != 0;
                c.lastRead = r.nextBoolean() ? TICK : TICK - 1 - r.nextInt(50);
                cs.add(c);
            }
            // 改前
            Tape oldTape = new Tape(cs);
            List<Integer> oldHigh = new ArrayList<>(), oldGround = new ArrayList<>();
            int oldTests = 0;
            for (Cand c : cs) {
                if (oldHigh.size() >= MAX && oldGround.size() >= MAX) continue;
                oldTests++;
                if (!c.enemy) continue;
                threat(oldTape, c, oldHigh, oldGround);
            }
            // 改后（生产代码的 admit / threatKind）
            Tape newTape = new Tape(cs);
            List<Integer> newHigh = new ArrayList<>(), newGround = new ArrayList<>();
            int[] newTests = {0};
            for (Cand c : cs) {
                if (newHigh.size() >= MAX && newGround.size() >= MAX) continue;
                boolean in = SnapshotBuilder.admit(c, newTape::peek,
                        f -> SnapshotBuilder.threatKind(f, 0, 64, 0, newHigh.size(), newGround.size()), e -> {
                            newTests[0]++;
                            return e.enemy;
                        });
                if (!in) continue;
                threat(newTape, c, newHigh, newGround);
            }
            assertEquals(oldHigh, newHigh, "round " + round);
            assertEquals(oldGround, newGround, "round " + round);
            assertEquals(oldTape.registered, newTape.registered, "round " + round);
            assertEquals(oldTape.lastRead, newTape.lastRead, "round " + round);
            assertTrue(newTests[0] <= oldTests);
            skippedTests += oldTests - newTests[0];
        }
        assertTrue(skippedTests > 1000, "the reorder actually skips enemy tests: " + skippedTests);
    }

    @Test
    void kindMatchesOriginalExpression() {
        Random r = new Random(2);
        for (int i = 0; i < 100000; i++) {
            WorldTape.Frame f = new WorldTape.Frame();
            f.x = r.nextGaussian() * 8;
            f.y = r.nextGaussian() * 3;
            f.z = r.nextGaussian() * 8;
            f.mainClass = r.nextBoolean() ? "mace" : r.nextBoolean() ? "sword" : null;
            f.gliding = r.nextBoolean();
            int threats = r.nextInt(5), grounds = r.nextInt(5);
            double px = r.nextGaussian(), py = r.nextGaussian(), pz = r.nextGaussian();
            // 改前 threat() 里的原式
            boolean high = f.y - py >= 2;
            boolean reject = high ? !("mace".equals(f.mainClass) || f.gliding) || threats >= 3
                    : !"mace".equals(f.mainClass) || Math.hypot(f.x - px, f.z - pz) > SnapshotBuilder.GROUND_RADIUS || grounds >= SnapshotBuilder.GROUND_MAX;
            int k = SnapshotBuilder.threatKind(f, px, py, pz, threats, grounds);
            assertEquals(reject ? 0 : high ? 1 : 2, k);
        }
    }
}
