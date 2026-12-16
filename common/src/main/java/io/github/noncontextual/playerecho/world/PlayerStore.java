package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

public final class PlayerStore {
    private final Path directory;
    private final Map<UUID, JsonObject> loaded = new HashMap<>();

    public PlayerStore(Path directory) {
        this.directory = directory;
    }

    private Path file(UUID owner) {
        return directory.resolve(owner.toString()).resolve("presets.json");
    }

    private static boolean current(JsonObject root) {
        for (var key : SaveSchema.PLAYER) {
            var value = root.get(key.name());
            if (value == null) continue;
            if (!SaveSchema.fits(key.shape(), value)) return false;
            if (key.version() == 1 && (!(value instanceof JsonObject table)
                    || !new JsonPrimitive(1).equals(table.get("format")) || !table.has("rows") || !table.get("rows").isJsonArray()
                    || !(table.get("nextNo") instanceof JsonPrimitive n) || !n.isNumber() || n.getAsBigDecimal().intValueExact() < 1)) return false;
        }
        return true;
    }

    private JsonObject load(UUID owner) {
        if (loaded.containsKey(owner)) return loaded.get(owner);
        Path path = file(owner);
        try {
            JsonObject root;
            if (Files.notExists(path)) {
                root = new JsonObject();
                root.addProperty("format", SaveSchema.VERSION);
            } else root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            SaveSchema.requireVersion(root, "format");
            if (!current(root)) throw new IOException("invalid player document or version");
            loaded.put(owner, root);
            return root;
        } catch (IOException | RuntimeException bad) {
            ModLog.dataFailure(path.toString(), bad);
            loaded.put(owner, null);
            return null;
        }
    }

    public synchronized JsonObject read(UUID owner) {
        JsonObject root = owner == null ? null : load(owner);
        return root == null ? new JsonObject() : root.deepCopy();
    }

    public synchronized boolean edit(UUID owner, Predicate<JsonObject> change) {
        JsonObject before = owner == null ? null : load(owner);
        if (before == null) return false;
        Path path = file(owner);
        try {
            JsonObject copy = before.deepCopy();
            if (!change.test(copy) || !current(copy)) return false;
            SaveSchema.requireVersion(copy, "format");
            if (copy.equals(before)) return true;
            Files.createDirectories(path.getParent());
            if (Files.exists(path)) Files.copy(path, path.resolveSibling("presets.json.bak"), StandardCopyOption.REPLACE_EXISTING);
            JsonFiles.replaceAtomic(path, copy.toString());
            loaded.put(owner, copy.deepCopy());
            return true;
        } catch (IOException | RuntimeException bad) {
            ModLog.dataFailure(path + "#" + bad.getMessage(), bad);
            return false;
        }
    }
}
