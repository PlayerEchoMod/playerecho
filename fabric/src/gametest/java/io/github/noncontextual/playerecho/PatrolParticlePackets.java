package io.github.noncontextual.playerecho;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Test-only observation after the native recipient-specific particle sender accepted a dispatch. */
public final class PatrolParticlePackets {
    private static final Map<UUID, Integer> COUNTS = new HashMap<>();
    private PatrolParticlePackets() {}
    static void watch(UUID... recipients) { COUNTS.clear(); for (var id : recipients) COUNTS.put(id, 0); }
    static void reset() { COUNTS.replaceAll((id, count) -> 0); }
    static int count(UUID recipient) { return COUNTS.getOrDefault(recipient, 0); }
    static void stop() { COUNTS.clear(); }
    public static void accepted(UUID recipient, boolean accepted) {
        if (accepted && COUNTS.containsKey(recipient)) COUNTS.computeIfPresent(recipient, (id, count) -> count + 1);
    }
}
