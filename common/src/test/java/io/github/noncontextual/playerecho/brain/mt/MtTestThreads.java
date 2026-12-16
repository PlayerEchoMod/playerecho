package io.github.noncontextual.playerecho.brain.mt;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** 单测里在 BrainWorker 上跑一段代码，返回它抛出的异常（没抛为 null） */
public final class MtTestThreads {
    private MtTestThreads() {}

    public static Throwable onWorker(Runnable r) {
        Throwable[] thrown = {null};
        BrainWorker w = new BrainWorker(() -> {
            try {
                r.run();
            } catch (Throwable t) {
                thrown[0] = t;
            }
        }, "mt-test-worker");
        w.start();
        try {
            w.join(5000);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        assertFalse(w.isAlive(), "worker must finish within 5 s");
        return thrown[0];
    }
}
