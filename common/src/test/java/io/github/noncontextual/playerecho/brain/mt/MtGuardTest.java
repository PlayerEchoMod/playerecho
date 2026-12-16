package io.github.noncontextual.playerecho.brain.mt;

import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.perception.LosCache;
import io.github.noncontextual.playerecho.brain.perception.MobIndex;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 守卫（perf_mt.md §3.5）：只许主线程做的调用在 BrainWorker 上抛 IllegalStateException（消息带 [mt] 与调用名），主线程上照常。
 * 取区块那两处的 mixin 守卫在 GameTest（MtGameTests）里测；这里测我们自己代码里的守卫与工作线程上的剖析分流
 */
class MtGuardTest {
    private static void guarded(String name, Runnable r) {
        Throwable t = MtTestThreads.onWorker(r);
        assertInstanceOf(IllegalStateException.class, t, name + " must throw on a brain worker");
        assertTrue(t.getMessage().startsWith("[mt] "), t.getMessage());
        assertTrue(t.getMessage().contains(name), t.getMessage());
    }

    @Test
    void everyRngDrawThrowsOnAWorkerAndDrawsNothing() {
        Rng rng = Rng.of(new SplittableRandom(1));
        long before = Rng.DRAWS[0];
        guarded("Rng.nextDouble", rng::nextDouble);
        guarded("Rng.nextFloat", rng::nextFloat);
        guarded("Rng.nextInt", () -> rng.nextInt(5));
        guarded("Rng.nextLong", rng::nextLong);
        guarded("Rng.nextBoolean", rng::nextBoolean);
        guarded("Rng.nextGaussian", rng::nextGaussian);
        assertEquals(before, Rng.DRAWS[0], "a refused draw is not counted");
        // 主线程上序列不受影响：与直接用同一种子的 SplittableRandom 相同
        assertEquals(new SplittableRandom(1).nextDouble(), rng.nextDouble());
    }

    @Test
    void sharedBrainTablesRefuseWorkers() {
        guarded("Prof.key", () -> Prof.key("a", "b"));
        guarded("Prof.key", () -> Prof.key("a", "b", "c", "d"));
        guarded("WorldTape.at", () -> WorldTape.at(null, 0, 0));
        guarded("WorldTape.peek", () -> WorldTape.peek(null, 0, 0));
        guarded("WorldTape.clientPos", () -> WorldTape.clientPos(null, 0));
        guarded("WorldTape.beginBatch", WorldTape::beginBatch);
        guarded("LosCache.canSee", () -> LosCache.canSee(null, null, 1, true));
        guarded("PlayerIndex.beginDecisions", () -> PlayerIndex.beginDecisions(null, java.util.List.of(), 0, 1, e -> null, BrainSystem::drain));
        guarded("MobIndex.box", () -> MobIndex.box(null, null, null, null));
        guarded("BrainSystem.tick", () -> BrainSystem.tick(0, false));
        assertEquals("ab", Prof.key("a", "b"), "main thread unaffected");
    }

    @Test
    void workerProfilingGoesToItsOwnTableAndDrainsIntoTheSharedOne() {
        String key = "mt:test:workerProf", ckey = "mt:test:workerCount";
        Prof.PROF.remove(key);
        Prof.COUNTS.remove(ckey);
        BrainWorker[] self = {null};
        BrainWorker w = new BrainWorker(() -> {
            Prof.prof(key, 5);
            Prof.prof(key, 7);
            Prof.count(ckey, 3);
        }, "mt-test-prof");
        self[0] = w;
        w.start();
        assertDoesNotThrow(() -> w.join(5000));
        assertNull(Prof.PROF.get(key), "workers never write the shared map");
        Prof.prof(key, 1);
        BrainSystem.drain(w);
        assertArrayEquals(new long[]{13, 3}, Prof.PROF.get(key));
        assertArrayEquals(new long[]{3, 1}, Prof.COUNTS.get(ckey));
        BrainSystem.drain(w);
        assertArrayEquals(new long[]{13, 3}, Prof.PROF.get(key), "drain empties the worker's table");
        Prof.PROF.remove(key);
        Prof.COUNTS.remove(ckey);
    }

    @Test
    void workerProfilingCannotInvokeTheServerTap() {
        var previous = Prof.profTap;
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        Prof.profTap = (key, ns) -> calls.incrementAndGet();
        String key = "mt:test:tap";
        try {
            assertNull(MtTestThreads.onWorker(() -> Prof.prof(key, 1)));
            assertEquals(0, calls.get());
            Prof.prof(key, 1);
            assertEquals(1, calls.get());
        } finally {
            Prof.profTap = previous;
            Prof.PROF.remove(key);
        }
    }
}
