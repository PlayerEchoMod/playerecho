package io.github.noncontextual.playerecho.brain.mt;

import java.util.ArrayList;
import java.util.List;

/** docs/design/perf_parallel_decide.md S01 */
public final class PlayerProximity {
    public static final double MATES = 8.5;
    public static final double THREATS = 32;

    public record Center(String dimension, double x, double y, double z) {
        public static Center of(DecisionFrame.Player player) {
            return new Center(player.dimension(), player.x(), player.y(), player.z());
        }
    }

    public record Candidates(List<DecisionFrame.Player> mates, List<DecisionFrame.Player> threats, int excludedTeam) {
        public Candidates {
            mates = List.copyOf(mates);
            threats = List.copyOf(threats);
        }

        public List<DecisionFrame.Player> atRadius(double radius, int excludedTeam) {
            if (radius == MATES && excludedTeam == 0) return mates;
            if (radius == THREATS && excludedTeam == this.excludedTeam) return threats;
            return null;
        }
    }

    private PlayerProximity() {}

    static Candidates decide(DecisionFrame frame, DecisionFrame.Player observer) {
        var mates = new ArrayList<DecisionFrame.Player>();
        var threats = new ArrayList<DecisionFrame.Player>();
        frame.nearby(observer, MATES, mates::add);
        int team = observer.team();
        frame.nearby(observer, THREATS, other -> {
            if (team == 0 || other.team() != team) threats.add(other);
        });
        return new Candidates(mates, threats, team);
    }
}
