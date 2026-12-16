package io.github.noncontextual.playerecho.unit;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MaceKitTest {
    @Test void spawnPrefersTheFirstNonBreachMace() {
        assertEquals(6, UnitFixtures.primaryMace(i -> i == 5 || i == 6, i -> i == 5));
        assertEquals(5, UnitFixtures.primaryMace(i -> i == 5 || i == 6, i -> true));
        assertEquals(5, UnitFixtures.primaryMace(i -> i == 5 || i == 6, i -> false));
        assertEquals(-1, UnitFixtures.primaryMace(i -> false, i -> false));
    }
}
