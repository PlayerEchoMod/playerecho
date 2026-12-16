package io.github.noncontextual.playerecho.boot;

import java.util.List;

public final class RuntimeFixtures {
    private RuntimeFixtures() {}

    private static final java.util.Set<String> EVERY = java.util.Set.of("SoloBots", "Stagger", "NavBudget", "DescendLog", "PhysicsAudit");
    private static final java.util.Set<String> ALONE = java.util.Set.of("LeaderNotify", "LeaderTrails", "LeaderFooting", "LeaderClick", "LeaderDispatcher");

    public static void betweenTests(boolean alone) {
        for (RuntimeState.Owner o : RuntimeState.OWNERS) {
            if (o.phase() == RuntimeState.Phase.STOPPED && (EVERY.contains(o.name()) || alone && ALONE.contains(o.name())))
                o.clear().accept(null);
        }
    }

    public static java.util.Map<String, String> delegates() {
        return java.util.Map.copyOf(RuntimeState.DELEGATES);
    }

    public static List<RuntimeState.Owner> owners() {
        return List.copyOf(RuntimeState.OWNERS);
    }
}
