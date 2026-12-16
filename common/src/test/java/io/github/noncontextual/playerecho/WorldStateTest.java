package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullCrew;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class WorldStateTest {
    @Test
    void editRollsBackBothLiveStateAndDocumentKeysWhenSaveIsUnavailable() {
        JsonObject root = WorldState.root();
        String existing = "testEditExisting", added = "testEditAdded";
        root.addProperty(existing, "before");
        var live = new AtomicInteger(1);
        try {
            assertFalse(WorldState.saveEdit(List.of(existing, added), () -> {
                live.set(2);
                root.addProperty(existing, "edited");
                root.addProperty(added, true);
            }, () -> live.set(1)));
            assertEquals(1, live.get());
            assertEquals("before", root.get(existing).getAsString());
            assertFalse(root.has(added));
        } finally {
            root.remove(existing);
            root.remove(added);
        }
    }

    @Test
    void nullCrewRoundTrips(@TempDir Path dir) throws Exception {
        String crew = "{\"schemaVersion\":\"1.0.0\",\"unitCap\":7,\"nullCrew\":{\"00000000-0000-0000-0000-00000000000a\":{\"name\":\"Alice\",\"since\":1}}}";
        Files.writeString(dir.resolve("playerecho.json"), crew);
        JsonObject root = WorldState.read(dir);
        assertEquals(JsonParser.parseString(crew), root);
        assertEquals(java.util.List.of(java.util.UUID.fromString("00000000-0000-0000-0000-00000000000a")), NullCrew.ids(root));
    }
}
