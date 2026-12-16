package io.github.noncontextual.playerecho.army;

import java.util.Collection;
import java.util.Set;

/** A selection of stable squad IDs, or the explicit all-squads wildcard. */
public record SquadScope(boolean all, Set<Integer> squads) {
    public static final SquadScope ALL = new SquadScope(true, Set.of());
    public static final SquadScope NONE = new SquadScope(false, Set.of());

    public SquadScope {
        squads = Set.copyOf(squads);
    }

    public static SquadScope of(Collection<Integer> ids) {
        return ids.isEmpty() ? NONE : new SquadScope(false, Set.copyOf(ids));
    }

    public static SquadScope of(int id) {
        return new SquadScope(false, Set.of(id));
    }

    public boolean contains(int id) {
        return all ? id >= 0 && id < Squad.COUNT : squads.contains(id);
    }

    public boolean isEmpty() {
        return !all && squads.isEmpty();
    }
}
