package io.github.noncontextual.playerecho.move;

import java.util.LinkedHashMap;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;

/** One request token per solver, one FIFO and allowance per live world. */
public final class FlightPlanAdmission {
    private static final class Allowance {
        final LinkedHashMap<FlightPlanAdmission, Long> waiting = new LinkedHashMap<>();
        long tick = Long.MIN_VALUE;
        int grants;
    }

    private static final WeakHashMap<ServerLevel, Allowance> worlds = new WeakHashMap<>();

    public static void clear() { worlds.clear(); }

    public boolean grant(ServerLevel world, long now) {
        var budget = worlds.computeIfAbsent(world, ignored -> new Allowance());
        if (budget.tick != now) {
            budget.tick = now;
            budget.grants = 0;
        }
        // Keep FIFO across tick order changes, but a solver that skipped a whole tick
        // must rejoin at the back. Otherwise a lost target can stall every active solver.
        while (!budget.waiting.isEmpty() && now - budget.waiting.firstEntry().getValue() > 1)
            budget.waiting.pollFirstEntry();
        budget.waiting.put(this, now);
        if (budget.grants >= 2 || budget.waiting.firstEntry().getKey() != this) return false;
        budget.waiting.pollFirstEntry();
        budget.grants++;
        return true;
    }
}
