package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SaveVersionTest {
    @TempDir Path dir;

    private static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    @Test void rejectMissingAndForeignVersionsWithoutChangingFiles() throws Exception {
        for (String version : java.util.List.of("null", "2", "\"0.9.9\"", "\"1.0.1\"", "1.0")) {
            for (String key : java.util.List.of(SaveSchema.VERSION_KEY, "format")) {
                Path file = dir.resolve(key.equals("format") ? "config-scope.json" : WorldState.FILE);
                String raw = version.equals("null") ? "{}" : "{\"" + key + "\":" + version + "}";
                Files.writeString(file, raw);
                var ex = assertThrows(java.io.IOException.class, () -> {
                    if (key.equals("format")) new ConfigurationScope(file, new JsonObject());
                    else WorldState.read(dir);
                });
                org.junit.jupiter.api.Assertions.assertTrue(ex.getMessage().contains("1.0.0"));
                assertEquals(raw, Files.readString(file));
            }
        }
    }

    @Test void freshDocumentsUseOneVersion() throws Exception {
        var world = WorldState.read(dir);
        assertEquals("1.0.0", world.get(SaveSchema.VERSION_KEY).getAsString());
        Path file = dir.resolve("config-scope.json");
        var scope = new ConfigurationScope(file, world);
        var saved = scope.toggle(world, dir.resolve(WorldState.FILE));
        assertEquals("1.0.0", json(Files.readString(file)).get("format").getAsString());
        assertEquals(saved, WorldState.read(dir));
    }
}
