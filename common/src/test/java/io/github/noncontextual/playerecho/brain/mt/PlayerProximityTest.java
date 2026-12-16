package io.github.noncontextual.playerecho.brain.mt;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerProximityTest {
    @Test
    void bothListsMatchIndependentQueriesAndKeepIndexOrder() {
        var rng = new Random(1129);
        var rows = new ArrayList<DecisionFrame.Player>();
        rows.add(player(0, 0, 0, 0));
        rows.add(player(1, -8.5, 0, 0));
        rows.add(player(2, 0, 8.5, 0));
        rows.add(player(3, 0, 0, Math.nextUp(8.5)));
        rows.add(player(4, 32, 0, 0));
        for (int i = 5; i < 300; i++) rows.add(player(i, rng.nextInt(180) - 90, rng.nextInt(20) - 10, rng.nextInt(180) - 90));
        var frame = new DecisionFrame(new DecisionFrame.Stamp(1, 2, 3, 4), rows);
        for (var observer : rows) {
            var candidates = PlayerProximity.decide(frame, observer);
            for (double radius : List.of(PlayerProximity.MATES, PlayerProximity.THREATS)) {
                var expected = new ArrayList<DecisionFrame.Player>();
                frame.nearby(observer, radius, expected::add);
                assertEquals(expected, candidates.atRadius(radius, 0));
            }
        }
        var first = PlayerProximity.decide(frame, rows.getFirst());
        assertNull(first.atRadius(16, 0));
        assertThrows(UnsupportedOperationException.class, first.mates()::clear);
        assertThrows(UnsupportedOperationException.class, first.threats()::clear);
    }

    private static DecisionFrame.Player player(int id, double x, double y, double z) {
        return new DecisionFrame.Player(new UUID(0, id), id, "overworld", x, y, z);
    }
}
