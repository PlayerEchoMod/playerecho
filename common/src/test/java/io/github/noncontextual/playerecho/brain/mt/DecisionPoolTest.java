package io.github.noncontextual.playerecho.brain.mt;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DecisionPoolTest {
    @Test
    void publishesNoPartialResultWhenAWorkerFails() {
        var input = List.of(3, 1, 2);
        try (var pool = new DecisionPool(2)) {
            var result = pool.map("test", input, value -> {
                if (value == 1 && MtGuard.onWorker())
                    throw new IllegalStateException("worker fault");
                return value * value;
            });
            assertEquals(List.of(9, 1, 4), result);
        }
    }

    @Test
    void guardViolationFailsTheBatchWithoutRerunningOnTheServer() {
        try (var pool = new DecisionPool(1)) {
            assertThrows(MtGuard.Violation.class, () -> pool.map("guard test", List.of(1), value -> {
                MtGuard.check("forbidden world call");
                return value;
            }));
        }
    }

    @Test
    void snapshotBatchNeverReplaysWorkThatMayHaveMutatedLocalMemory() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        try (var pool = new DecisionPool(1)) {
            assertThrows(IllegalStateException.class, () -> pool.mapSnapshots(List.of(1, 2), value -> {
                calls.incrementAndGet();
                if (value == 2) throw new IllegalStateException("snapshot failure");
                return value;
            }));
        }
        assertEquals(2, calls.get());
    }

    @Test
    void decisionBatchNeverReplaysWorkerPreparation() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        try (var pool = new DecisionPool(1)) {
            assertThrows(IllegalStateException.class, () -> pool.mapDecisions(List.of(1, 2), value -> {
                calls.incrementAndGet();
                if (value == 2) throw new IllegalStateException("decision preparation failure");
                return value;
            }));
        }
        assertEquals(2, calls.get());
    }

    @Test
    void interruptedServerWaitsForWorkersBeforeReturning() throws InterruptedException {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var ranOnServer = new AtomicBoolean();
        var restoredInterrupt = new AtomicBoolean();
        var result = new AtomicReference<List<Integer>>();
        Thread server = new Thread(() -> {
            try (var pool = new DecisionPool(1)) {
                result.set(pool.map("read barrier", List.of(4), value -> {
                    if (MtGuard.onWorker()) {
                        started.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(ex);
                        }
                    } else {
                        ranOnServer.set(true);
                    }
                    return value;
                }));
                restoredInterrupt.set(Thread.currentThread().isInterrupted());
            } finally {
                finished.countDown();
            }
        }, "mt-test-server");
        server.setDaemon(true);
        server.start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            server.interrupt();
            assertFalse(finished.await(100, TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
            server.join(5000);
        }
        assertFalse(server.isAlive());
        assertEquals(List.of(4), result.get());
        assertTrue(restoredInterrupt.get());
        assertFalse(ranOnServer.get());
    }

    @Test
    void everyWorkerCountPublishesTheReferenceInTheSameOrder() {
        var random = new Random(1129);
        var players = new ArrayList<DecisionFrame.Player>();
        for (int i = 0; i < 300; i++) {
            players.add(new DecisionFrame.Player(new UUID(0, i), i, i % 2 == 0 ? "overworld" : "nether",
                    random.nextDouble(-40, 40), random.nextDouble(-10, 10), random.nextDouble(-40, 40)));
        }
        var ids = players.reversed().stream().map(DecisionFrame.Player::id).toList();
        for (int threads : List.of(1, 2, 4, 7, 8)) {
            try (var pool = new DecisionPool(threads)) {
                for (int tick = 0; tick < 20; tick++) {
                    var frame = new DecisionFrame(new DecisionFrame.Stamp(1, tick, 0, 0), players);
                    var batch = new DecisionBatch(frame, ids);
                    var reference = batch.reference();
                    var parallel = pool.compute(batch);
                    assertEquals(reference, parallel, "threads=" + threads + ", tick=" + tick);
                    assertEquals(List.copyOf(reference.keySet()), List.copyOf(parallel.keySet()));
                }
            }
        }
    }
}
