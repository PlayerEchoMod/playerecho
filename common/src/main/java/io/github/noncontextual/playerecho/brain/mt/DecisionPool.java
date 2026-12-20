package io.github.noncontextual.playerecho.brain.mt;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.core.Prof;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;

/** docs/design/perf_parallel_decide.md §1, §6 */
public final class DecisionPool implements AutoCloseable {
    private final int threads;
    private final ExecutorService executor;
    private final List<BrainWorker> workers = new CopyOnWriteArrayList<>();
    private final Consumer<BrainWorker> drain;

    public DecisionPool(int threads) {
        this(threads, worker -> {});
    }

    public DecisionPool(int threads, Consumer<BrainWorker> drain) {
        if (threads <= 0) throw new IllegalArgumentException("Worker count must be positive");
        this.threads = threads;
        this.drain = drain;
        var names = new AtomicInteger();
        executor = Executors.newFixedThreadPool(threads, task -> {
            var worker = new BrainWorker(task, "playerecho-decide-" + names.incrementAndGet());
            workers.add(worker);
            return worker;
        });
    }

    public int threads() {
        return threads;
    }

    public Map<PlayerProximity.Center, PlayerProximity.Candidates> compute(DecisionBatch batch) {
        int size = batch.roster().size();
        if (size == 0) return Map.of();
        var completed = run("player proximity", "sys:decisionJoin", size, batch::compute, true);
        if (completed == null) return Map.of();
        long commit = Prof.t0();
        var result = batch.commit(batch.roster().getFirst().stamp(), completed);
        Prof.lap("sys:decisionCommit", commit);
        return result;
    }

    /** docs/design/perf_parallel_decide.md §1.5 */
    public <I, O> List<O> map(String stage, List<I> input, Function<I, O> compute) {
        var frozen = List.copyOf(input);
        var results = run(stage, "sys:decisionValuesJoin", frozen.size(), slot -> compute.apply(frozen.get(slot)), true);
        return results != null ? results : frozen.stream().map(compute).toList();
    }

    /** docs/design/perf_parallel_decide.md ADR M2 */
    public <I, O> List<O> mapSnapshots(List<I> input, Function<I, O> compute) {
        var frozen = List.copyOf(input);
        return run("snapshot", "sys:snapshotJoin", frozen.size(), slot -> compute.apply(frozen.get(slot)), false);
    }

    /** Preparation owns the soldier's state; rerunning a partially completed batch would advance it again. */
    public <I, O> List<O> mapDecisions(List<I> input, Function<I, O> compute) {
        var frozen = List.copyOf(input);
        return run("decision", "sys:decisionValuesJoin", frozen.size(), slot -> compute.apply(frozen.get(slot)), false);
    }

    private <O> List<O> run(String stage, String joinKey, int size, IntFunction<O> compute, boolean retry) {
        MtGuard.check("DecisionPool.run");
        if (size == 0) return List.of();
        int slices = Math.min(size, threads);
        var tasks = new ArrayList<Future<?>>(slices);
        // 谁空谁领下一名：一名兵碰上长寻路时，只占住一个线程
        var next = new AtomicInteger();
        var slots = new Object[size];
        long start = Prof.t0();
        for (int slice = 0; slice < slices; slice++) {
            Callable<Void> task = () -> {
                for (int slot; (slot = next.getAndIncrement()) < size; ) {
                    if (Thread.interrupted()) throw new InterruptedException();
                    slots[slot] = compute.apply(slot);
                }
                return null;
            };
            tasks.add(executor.submit(task));
        }
        Exception failure = null;
        MtGuard.Violation violation = null;
        boolean interrupted = false;
        // perf_parallel_decide.md ADR M1
        for (var future : tasks) {
            for (;;) {
                try {
                    future.get();
                    break;
                } catch (InterruptedException ex) {
                    interrupted = true;
                } catch (ExecutionException | CancellationException ex) {
                    if (violation == null && ex.getCause() instanceof MtGuard.Violation bad) violation = bad;
                    if (failure == null) failure = ex;
                    break;
                }
            }
        }
        try {
            Prof.lap(joinKey, start);
            // Only merge worker counters after every task has left the read barrier.
            if (Prof.profile) workers.forEach(drain);
            if (violation != null) throw violation;
            if (failure != null) {
                if (!retry) throw new IllegalStateException(stage + " batch failed", failure);
                discard(stage, failure);
                return null;
            }
            if (Prof.profile) Prof.count("decide:jobs", size);
            @SuppressWarnings("unchecked")
            var completed = (List<O>) java.util.Arrays.asList(slots);
            return completed;
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static void discard(String stage, Exception ex) {
        if (Prof.profile) Prof.count("decide:fallback", 1);
        ModLog.LOG.warn("[mt] {} batch discarded", stage, ex);
    }

    @Override
    public void close() {
        MtGuard.check("DecisionPool.close");
        executor.shutdownNow();
    }
}
