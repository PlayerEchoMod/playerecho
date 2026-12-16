package io.github.noncontextual.playerecho.brain.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 只改指定的 JSON，其余文件和目录列表沿用实际数据源。 */
public final class PatchedRegistry {
    private PatchedRegistry() {}

    public static ContentRegistry load(String path, Consumer<JsonObject> edit) throws Exception {
        return load(Map.of(path, edit));
    }

    public static ContentRegistry load(Map<String, Consumer<JsonObject>> edits) throws Exception {
        ContentRegistry.Source src = ContentRegistry.classpath();
        Map<String, String> files = new HashMap<>();
        for (var e : edits.entrySet()) {
            try (Reader in = src.open(e.getKey())) {
                JsonObject json = JsonParser.parseReader(in).getAsJsonObject();
                e.getValue().accept(json);
                files.put(e.getKey(), json.toString());
            }
        }
        return ContentRegistry.load(new ContentRegistry.Source() {
            @Override
            public Reader open(String path) throws IOException {
                String changed = files.get(path);
                return changed == null ? src.open(path) : new StringReader(changed);
            }

            @Override
            public List<String> list(String dir) throws IOException {
                return src.list(dir);
            }
        });
    }
}
