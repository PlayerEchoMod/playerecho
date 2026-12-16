package io.github.noncontextual.playerecho.brain.mt;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** ChunkView 的表（perf_mt.md §3.4）：只在主线程填、没加载的不记、卸载即删、工作线程查不到就中止而不是去问 chunk manager */
class ChunkTableTest {
    /** 假的 chunk manager：key → 区块（null = 没加载），数被问了几次 */
    private static final class Loader {
        final Map<Long, String> loaded = new HashMap<>();
        int asks;

        String load(long key) {
            asks++;
            return loaded.get(key);
        }
    }

    @Test
    void filledOnMainReadOnWorkerReturnsTheSameObject() {
        Loader l = new Loader();
        String chunk = new String("chunk-1-2");
        l.loaded.put(12L, chunk);
        ChunkTable<String> t = new ChunkTable<>(l::load);
        assertSame(chunk, t.prefetch(12L));
        Object[] read = {null};
        assertNull(MtTestThreads.onWorker(() -> read[0] = t.get(12L)));
        assertSame(chunk, read[0]);
        assertSame(chunk, t.prefetch(12L));
        assertEquals(1, l.asks, "a filled entry is not asked again");
    }

    @Test
    void workerMissAbortsInsteadOfLoading() {
        Loader l = new Loader();
        l.loaded.put(7L, "seven");
        ChunkTable<String> t = new ChunkTable<>(l::load);
        Throwable thrown = MtTestThreads.onWorker(() -> t.get(7L));
        assertInstanceOf(MtAbort.class, thrown);
        assertEquals(0, l.asks, "the worker never reaches the chunk manager");
    }

    @Test
    void workerCannotFillOrUnload() {
        ChunkTable<String> t = new ChunkTable<>(k -> "x");
        assertInstanceOf(IllegalStateException.class, MtTestThreads.onWorker(() -> t.prefetch(1L)));
        assertInstanceOf(IllegalStateException.class, MtTestThreads.onWorker(() -> t.unload(1L)));
        assertEquals(0, t.size());
    }

    @Test
    void notLoadedIsNotCachedAcrossAsks() {
        Loader l = new Loader();
        ChunkTable<String> t = new ChunkTable<>(l::load);
        assertNull(t.prefetch(3L));
        assertNull(t.peek(3L));
        l.loaded.put(3L, "now loaded");
        assertEquals("now loaded", t.prefetch(3L));
        assertEquals(2, l.asks);
    }

    @Test
    void unloadDropsTheEntryAndAWorkerReadThenAborts() {
        Loader l = new Loader();
        l.loaded.put(5L, "five");
        ChunkTable<String> t = new ChunkTable<>(l::load);
        t.prefetch(5L);
        t.unload(5L);
        assertInstanceOf(MtAbort.class, MtTestThreads.onWorker(() -> t.get(5L)));
        String fresh = new String("five again");
        l.loaded.put(5L, fresh);
        assertSame(fresh, t.prefetch(5L), "after unload the reloaded object is what the table holds");
    }
}
