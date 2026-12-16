package io.github.noncontextual.playerecho.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** SAVERETRY1213 */
class JsonFilesTest {
    @TempDir
    Path dir;

    private static JsonFiles.Mover deniedTimes(int n, int[] calls) {
        return (from, to) -> {
            if (calls[0]++ < n) throw new AccessDeniedException(from + " -> " + to);
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        };
    }

    private boolean noTemp() throws Exception {
        try (var s = Files.list(dir)) {
            return s.noneMatch(p -> p.getFileName().toString().endsWith(".tmp"));
        }
    }

    @Test
    void transientDenialIsRetried() throws Exception {
        Path target = dir.resolve("playerecho.json");
        Files.writeString(target, "old");
        int[] calls = {0};
        JsonFiles.writeAtomic(target, "{\"a\":1}", deniedTimes(2, calls));
        assertEquals(3, calls[0]);
        assertEquals("{\"a\":1}", Files.readString(target, StandardCharsets.UTF_8));
        assertFalse(!noTemp(), "temp file removed");
    }

    @Test
    void persistentDenialFallsBackToCopy() throws Exception {
        Path target = dir.resolve("playerecho.json");
        Files.writeString(target, "old");
        int[] calls = {0};
        JsonFiles.writeAtomic(target, "{\"b\":2}", deniedTimes(Integer.MAX_VALUE, calls));
        assertEquals(JsonFiles.MOVE_TRIES, calls[0]);
        assertEquals("{\"b\":2}", Files.readString(target, StandardCharsets.UTF_8));
        assertFalse(!noTemp(), "temp file removed");
    }

    @Test
    void otherErrorsStillPropagate() throws Exception {
        Path target = dir.resolve("playerecho.json");
        assertThrows(java.io.IOException.class, () -> JsonFiles.writeAtomic(target, "{}", (from, to) -> { throw new java.io.IOException("disk"); }));
        assertFalse(!noTemp(), "temp file removed");
    }
}
