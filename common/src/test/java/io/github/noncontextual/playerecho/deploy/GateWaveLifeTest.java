package io.github.noncontextual.playerecho.deploy;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class GateWaveLifeTest {
    @Test void twoWavesCannotShareALifeAndCancellationReleasesIt() {
        var names = List.of("one", "alias", "unknown");
        var lives = Map.of("one", "a", "alias", "a");
        var first = GateWave.selectLives(names, lives::get, Set.of());
        assertEquals(Map.of("one", "a"), first);
        var held = Set.copyOf(first.values());
        assertTrue(GateWave.selectLives(names, lives::get, held).isEmpty());
        assertEquals(Map.of("one", "b"), GateWave.selectLives(names, Map.of("one", "b")::get, held));
        assertEquals(first, GateWave.selectLives(names, lives::get, Set.of()));
    }
}
