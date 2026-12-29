package io.github.noncontextual.playerecho.deploy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StrikeDefaultsTest {
    private static final UUID ME = new UUID(0, 1), OTHER = new UUID(0, 2);

    private static void save(JsonObject root, UUID player, String army, int wave) {
        var s = StrikeStore.read(root, player, army);
        s.deployWave = wave;
        s.targetName = "Steve";
        s.fillScope = 3;
        StrikeStore.write(root, player, army, s);
    }

    @Test
    void resetsOneArmyAndKeepsTheRest() {
        var root = new JsonObject();
        int wave = new StrikeSettings().deployWave + 1;
        assertEquals(List.of(), StrikeDefaults.changed(root, ME));
        save(root, ME, "null", wave);
        save(root, ME, "nether", wave);
        save(root, OTHER, "null", wave);
        assertEquals(List.of("null", "nether"), StrikeDefaults.changed(root, ME));

        StrikeDefaults.clear(root, ME, "null");
        assertEquals(List.of("nether"), StrikeDefaults.changed(root, ME));
        assertEquals(wave, StrikeStore.read(root, ME, "nether").deployWave);
        assertEquals(List.of("null"), StrikeDefaults.changed(root, OTHER));
        var s = StrikeStore.read(root, ME, "null");
        assertEquals(wave - 1, s.deployWave);
        assertEquals("Steve", s.targetName);
        assertEquals(3, s.fillScope);

        StrikeDefaults.clear(root, ME, "nether");
        assertEquals(List.of(), StrikeDefaults.changed(root, ME));
    }
}
