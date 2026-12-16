package io.github.noncontextual.playerecho.brain.mt;

import java.util.HashMap;
import java.util.Map;

/**
 * 大脑并行阶段的工作线程（perf_mt.md §3.5）。守卫按「当前线程是不是 BrainWorker」判；剖析 / 计数在工作线程上写本线程的表，
 * join 后由主线程 {@link #drain} 加回 Prof（求和与顺序无关；BrainSystem.drain）。MT-0 不起线程池，单测与守卫 GameTest 直接 new。
 */
public class BrainWorker extends Thread implements io.github.noncontextual.playerecho.brain.core.MtGuard.Worker {
    final Map<String, long[]> prof = new HashMap<>(), counts = new HashMap<>();

    public BrainWorker(Runnable task, String name) {
        super(task, name);
        setDaemon(true);
    }

    @Override
    public void prof(String key, long ns) {
        long[] a = prof.computeIfAbsent(key, k -> new long[2]);
        a[0] += ns;
        a[1]++;
    }

    @Override
    public void count(String key, long n) {
        long[] a = counts.computeIfAbsent(key, k -> new long[2]);
        a[0] += n;
        a[1]++;
    }

    /** 主线程在 join 之后调：把本线程攒的剖析与计数交给 into（键, 累计, 次数），并清空 */
    public void drain(Sink profInto, Sink countInto) {
        prof.forEach((k, a) -> profInto.add(k, a[0], a[1]));
        counts.forEach((k, a) -> countInto.add(k, a[0], a[1]));
        prof.clear();
        counts.clear();
    }

    public interface Sink {
        void add(String key, long sum, long samples);
    }
}
