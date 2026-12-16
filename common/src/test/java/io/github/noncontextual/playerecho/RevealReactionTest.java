package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.RevealReaction;
import org.junit.jupiter.api.Test;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class RevealReactionTest {
    @Test void fiftyMembersUseBoundedRandomCohorts() {
        var delays = RevealReaction.roll(50, new Random(17));
        assertEquals(50, delays.size());
        assertTrue(delays.stream().allMatch(t -> t >= 2 && t <= 16));
        assertEquals(15, delays.stream().distinct().count());
        assertNotEquals(delays, RevealReaction.roll(50, new Random(18)));
    }
    @Test void singleBotReactionIsRandomAndSmallBatchesAreStaggered() {
        var reactions = new java.util.HashSet<Integer>();
        var random = new Random(42);
        for (int i = 0; i < 100; i++) reactions.add(RevealReaction.roll(1, random).getFirst());
        assertTrue(reactions.size() > 1);
        assertEquals(3, RevealReaction.roll(3, random).stream().distinct().count());
    }
}
