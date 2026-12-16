package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.LeaderArmy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.function.Consumer;

public final class SummonStaging {
    private record Job<T>(LeaderArmy army, Queue<T> waiting, Consumer<T> attempt, Consumer<T> discard, int interval) {
        void advance() {
            T next = waiting.poll();
            if (next != null) attempt.accept(next);
        }

        void disband() {
            waiting.forEach(discard);
            waiting.clear();
        }
    }

    private static final Map<Object, Job<?>> JOBS = new LinkedHashMap<>();

    private SummonStaging() {}

    static <T> void queue(Object owner, LeaderArmy army, Queue<T> waiting, Consumer<T> attempt, Consumer<T> discard, int interval) {
        JOBS.put(owner, new Job<>(army, waiting, attempt, discard, Math.max(1, interval)));
    }

    static void tick(int now) {
        var entries = JOBS.values().iterator();
        while (entries.hasNext()) {
            var job = entries.next();
            if (now % job.interval() == 0) job.advance();
            if (job.waiting().isEmpty()) entries.remove();
        }
    }

    static void cancel(Object owner) {
        var job = JOBS.remove(owner);
        if (job != null) job.disband();
    }

    public static void cancelArmy(LeaderArmy army) {
        var jobs = JOBS.values().iterator();
        while (jobs.hasNext()) {
            var job = jobs.next();
            if (job.army() != army) continue;
            job.disband();
            jobs.remove();
        }
    }

    static void clear() {
        JOBS.values().forEach(Job::disband);
        JOBS.clear();
    }
}
