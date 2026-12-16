package io.github.noncontextual.playerecho.brain.mt;

import io.github.noncontextual.playerecho.brain.core.SpatialGrid;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/** docs/design/perf_parallel_decide.md §1, S01 */
public final class DecisionFrame {
    public record Stamp(long server, long tick, long configuration, long terrain) {}

    public record Player(UUID id, int incarnation, String dimension, double x, double y, double z, int team) {
        public Player(UUID id, int incarnation, String dimension, double x, double y, double z) {
            this(id, incarnation, dimension, x, y, z, 0);
        }

        public Player {
            Objects.requireNonNull(id);
            Objects.requireNonNull(dimension);
        }
    }

    private final Stamp stamp;
    private final Map<UUID, Player> players;
    private final Map<String, SpatialGrid> dimensions;

    public DecisionFrame(Stamp stamp, List<Player> playersInIndexOrder) {
        this.stamp = Objects.requireNonNull(stamp);
        Map<UUID, Player> byId = new HashMap<>();
        Map<String, SpatialGrid> grids = new HashMap<>();
        for (Player player : playersInIndexOrder) {
            if (byId.putIfAbsent(player.id(), player) != null)
                throw new IllegalArgumentException("Duplicate player " + player.id());
            grids.computeIfAbsent(player.dimension(), ignored -> new SpatialGrid())
                    .add(player.incarnation(), player.x(), player.y(), player.z(), player);
        }
        grids.values().forEach(SpatialGrid::prepareReadOnly);
        players = Map.copyOf(byId);
        dimensions = Map.copyOf(grids);
    }

    public Stamp stamp() {
        return stamp;
    }

    public Player player(UUID id) {
        return players.get(id);
    }

    public boolean current(Stamp currentStamp, Player currentBody) {
        return stamp.equals(currentStamp) && currentBody.equals(players.get(currentBody.id()));
    }

    void nearby(Player observer, double radius, Consumer<Player> output) {
        SpatialGrid grid = dimensions.get(observer.dimension());
        if (grid != null)
            grid.<Player>query(observer.x(), observer.y(), observer.z(), radius, entry -> output.accept(entry.ref()));
    }
}
