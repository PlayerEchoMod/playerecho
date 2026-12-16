package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CrowdDrawTest {
    @Test void independentOncePerSoldier() {
        for (int seed = 0; seed < 100; seed++) {
            Rng old = Rng.seeded(seed), control = Rng.seeded(seed);
            var before = GaitDraw.draw(HabitDraw.draw(ContentRegistry.get().unit("null", null), old), Rng.seeded(seed ^ GaitDraw.SEED));
            var expected = GaitDraw.draw(HabitDraw.draw(ContentRegistry.get().unit("null", null), control), Rng.seeded(seed ^ GaitDraw.SEED));
            var after = CrowdDraw.draw(before, Rng.seeded(seed ^ CrowdDraw.SEED));
            before.drawn().forEach((k, v) -> assertEquals(v, after.drawn().get(k), k));
            assertEquals(expected.profile().habitTree(), before.profile().habitTree());
            assertEquals(old.nextDouble(), control.nextDouble());
            assertFalse(before.profile().habitTree().has("crowd"));
            assertEquals(after.profile().habitTree(), CrowdDraw.draw(after, Rng.seeded(999)).profile().habitTree());
            assertEquals(7, after.drawn().size() - before.drawn().size());
            assertTrue(after.profile().num("crowd.ringRadius", 0) >= 4.3);
            assertTrue(after.profile().num("crowd.ringRadius", 99) <= 6);
            // R1126 H7 同目标人数饱和
            double half = after.profile().num("crowd.joinHalf", 0), stay = after.profile().num("crowd.joinStay", -1);
            assertTrue(half >= 1.5 && half <= 8, "joinHalf " + half);
            assertTrue(stay > 0 && stay < 1, "joinStay " + stay);
        }
    }
}
