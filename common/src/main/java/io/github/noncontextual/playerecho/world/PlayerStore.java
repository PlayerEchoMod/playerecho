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
    public static final String LAST_SPAR = "lastSpar";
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
                root.addProperty(Migration.KEY, Migration.CURRENT);
            } else root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            SaveSchema.requireVersion(root, "format");
            int from = Migration.version(root);
            if (Migration.player(owner, root)) {
                Path backup = path.resolveSibling("presets.json.v" + from + ".bak");
                if (Files.notExists(backup)) Files.copy(path, backup);
                JsonFiles.replaceAtomic(path, root.toString());
            }
            // 丢弃损坏的面板偏好，不让它阻断同一文档里的 Bot 和 Kit。下次正常保存时才写盘。
            if (root.has(LAST_SPAR) && !root.get(LAST_SPAR).isJsonObject()) root.remove(LAST_SPAR);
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

    /** 读不到或不合法时抛异常，不像 read 那样当空文档 */
    public synchronized JsonObject require(UUID owner) throws IOException {
        JsonObject root = owner == null ? null : load(owner);
        if (root == null) throw new IOException("unreadable player document " + owner);
        return root.deepCopy();
    }

    /** 整份写入；校验或写盘失败抛异常，内容没变不写 */
    public synchronized void write(UUID owner, JsonObject next) throws IOException {
        JsonObject before = require(owner);
        if (!current(next)) throw new IOException("invalid player document " + owner);
        SaveSchema.requireVersion(next, "format");
        if (next.equals(before)) return;
        Path path = file(owner);
        Files.createDirectories(path.getParent());
        if (Files.exists(path)) Files.copy(path, path.resolveSibling("presets.json.bak"), StandardCopyOption.REPLACE_EXISTING);
        JsonFiles.replaceAtomic(path, next.toString());
        loaded.put(owner, next.deepCopy());
    }

    /** 把现在的文档另存一份 presets.json.<时间>.bak；还没有文档时不用存。失败返回 false */
    public synchronized boolean backup(UUID owner) {
        Path path = file(owner);
        try {
            return Files.notExists(path) || keep(owner, "presets.json", Files.readString(path));
        } catch (IOException bad) {
            ModLog.dataFailure(path.toString(), bad);
            return false;
        }
    }

    /** 在这名玩家的文件夹里存一份 <name>.<时间>.bak */
    public synchronized boolean keep(UUID owner, String name, String text) {
        String at = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        Path path = file(owner).resolveSibling(name + "." + at + ".bak");
        try {
            Files.createDirectories(path.getParent());
            JsonFiles.replaceAtomic(path, text);
            return true;
        } catch (IOException bad) {
            ModLog.dataFailure(path.toString(), bad);
            return false;
        }
    }

    /** 没改动返回 true；读不到、校验或写盘失败返回 false 并记录 */
    public synchronized boolean edit(UUID owner, Predicate<JsonObject> change) {
        if (owner == null || load(owner) == null) return false;
        Path path = file(owner);
        try {
            JsonObject copy = require(owner);
            if (!change.test(copy)) return false;
            write(owner, copy);
            return true;
        } catch (IOException | RuntimeException bad) {
            ModLog.dataFailure(path + "#" + bad.getMessage(), bad);
            return false;
        }
    }
}
