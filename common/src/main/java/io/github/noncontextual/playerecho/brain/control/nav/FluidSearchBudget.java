package io.github.noncontextual.playerecho.brain.control.nav;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

/** water_exit.md §9 */
public final class FluidSearchBudget {
    public static final long NEVER = Long.MIN_VALUE;
    public static final int PER_TICK = 6;
    public static final FluidSearchBudget SERVER = new FluidSearchBudget();
    private static final int CAPACITY = 4096, TTL = 16;
    private final LinkedHashMap<UUID, Integer> waiting = new LinkedHashMap<>();
    private final Set<UUID> ready = new HashSet<>();
    private long tick = Long.MIN_VALUE;

    public boolean acquire(UUID owner, int now, long lastSearch) {
        if (lastSearch != NEVER && Integer.toUnsignedLong(now - (int) lastSearch) < 20) return false;
        if (now != tick) {
            if (now < tick) waiting.clear();
            tick = now;
            waiting.values().removeIf(seen -> tick - seen >= TTL);
            // Each search costs exactly one slot. Reserve the oldest requests before admitting new ones.
            ready.clear();
            for (UUID id : waiting.keySet()) {
                ready.add(id);
                if (ready.size() == PER_TICK) break;
            }
        }
        if (owner == null) return false;
        if (ready.remove(owner)) {
            waiting.remove(owner);
            return true;
        }
        if (waiting.size() < CAPACITY || waiting.containsKey(owner)) waiting.put(owner, now);
        return false;
    }
}
