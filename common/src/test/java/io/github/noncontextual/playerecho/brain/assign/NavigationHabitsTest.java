package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.TreeMap;
import static org.junit.jupiter.api.Assertions.*;

class NavigationHabitsTest {
    @Test
    void navigationHabitsAppendWithoutChangingAnyEarlierDraw() {
        var profile = ContentRegistry.get().unit("null", null);
        var without = profile.habitTree().deepCopy();
        without.remove("realism");
        without.getAsJsonObject("idle").remove("draw");
        for (long seed = 0; seed < 128; seed++) {
            var with = GaitDraw.draw(new HabitDraw.Result(profile, Map.of(), Map.of()), Rng.seeded(seed));
            var before = GaitDraw.draw(new HabitDraw.Result(profile.withHabits(without), Map.of(), Map.of()), Rng.seeded(seed));
            var earlier = new TreeMap<>(with.drawn());
            earlier.keySet().removeIf(k -> k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(before.drawn(), earlier);
            assertEquals(before.labels(), with.labels());
            assertEquals(before.drawn().size() + 6, with.drawn().size());
            assertTrue(with.profile().num("realism.routeJitter", -1) >= 0);
            assertTrue(with.profile().num("realism.routeJitter", -1) <= 0.6);
        }
    }
}
