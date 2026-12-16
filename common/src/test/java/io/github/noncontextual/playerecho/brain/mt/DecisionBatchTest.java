package io.github.noncontextual.playerecho.brain.mt;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class DecisionBatchTest {
    @Test
    void commitsInRegistrationOrderRegardlessOfCompletionOrder() {
        var random = new Random(1130);
        var players = IntStream.range(0, 700).mapToObj(DecisionBatchTest::player).toList();
        var ids = players.reversed().stream().map(DecisionFrame.Player::id).toList();
        var order = players.reversed().stream().map(PlayerProximity.Center::of).toList();
        var stamp = new DecisionFrame.Stamp(1, 3, 5, 8);
        var batch = new DecisionBatch(new DecisionFrame(stamp, players), ids);
        var completed = new ArrayList<>(IntStream.range(0, players.size()).mapToObj(batch::compute).toList());
        var reference = batch.reference();
        assertEquals(order, List.copyOf(reference.keySet()));
        for (int i = 0; i < 100; i++) {
            Collections.shuffle(completed, random);
            var actual = batch.commit(stamp, completed);
            assertEquals(order, List.copyOf(actual.keySet()));
            assertEquals(reference, actual);
        }
    }

    @Test
    void rejectsMissingDuplicateAndStaleResultsBeforePublication() {
        var stamp = new DecisionFrame.Stamp(1, 2, 3, 4);
        var players = List.of(player(1), player(2));
        var ids = players.stream().map(DecisionFrame.Player::id).toList();
        var batch = new DecisionBatch(new DecisionFrame(stamp, players), ids);
        var zero = batch.compute(0);
        var one = batch.compute(1);
        assertThrows(IllegalArgumentException.class, () -> batch.commit(stamp, List.of(zero)));
        assertThrows(IllegalArgumentException.class, () -> batch.commit(stamp, List.of(zero, zero)));
        var stale = new DecisionFrame.Stamp(1, 2, 3, 5);
        assertThrows(IllegalArgumentException.class, () -> batch.commit(stale, List.of(zero, one)));
        var previous = new DecisionBatch(new DecisionFrame(stale, players), ids);
        assertThrows(IllegalArgumentException.class, () -> batch.commit(stamp, List.of(zero, previous.compute(1))));
        assertEquals(batch.reference(), batch.commit(stamp, List.of(one, zero)));
    }

    private static DecisionFrame.Player player(int i) {
        return new DecisionFrame.Player(new UUID(0, i), i, "overworld", 50 * (i % 25), 0, 50 * (i / 25));
    }
}
