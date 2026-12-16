package io.github.noncontextual.playerecho.brain.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 参数记录从数据读：键缺了直接抛，不回落代码默认（AG1128 R6 S-T9：数据只在 JSON，Java 只校验；同 NullTuning、HabitView.need）。
 * path 用点分（"heal.hpAtOrBelow"）；报错带文件 id 与路径
 */
public final class JsonReq {
    private JsonReq() {}

    public static JsonElement at(JsonObject root, String path) {
        if (root == null) throw new IllegalArgumentException("no data block for " + path);
        JsonElement cur = root;
        for (String seg : path.split("\\.")) {
            cur = cur != null && cur.isJsonObject() ? cur.getAsJsonObject().get(seg) : null;
            if (cur == null) throw new IllegalArgumentException(where(root) + ": missing " + path);
        }
        return cur;
    }

    public static double num(JsonObject root, String path) {
        JsonElement e = at(root, path);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException(where(root) + ": " + path + " is not a number");
        return e.getAsDouble();
    }

    public static int integer(JsonObject root, String path) {
        return (int) num(root, path);
    }

    public static int exactInteger(JsonObject root, String path) {
        JsonElement value = at(root, path);
        if (!(value instanceof JsonPrimitive number) || !number.isNumber())
            throw new IllegalArgumentException(where(root) + ": " + path + " is not a number");
        return number.getAsBigDecimal().intValueExact();
    }

    /** Only an absent key uses the packaged default. The caller still decodes explicit values. */
    public static JsonElement valueOrDefault(JsonObject root, String key, String defaultPath) {
        JsonElement value = root.get(key);
        return value == null ? at(MissingValues.JSON, defaultPath) : value;
    }

    private static final class MissingValues {
        static final JsonObject JSON = resource("/fakesoldiers/numeric_missing_defaults.json");
    }

    public static JsonObject resource(String path) {
        try (var in = JsonReq.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalArgumentException("missing resource " + path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(path, e);
        }
    }

    public static JsonObject object(JsonObject root, String key) {
        return root != null && root.get(key) instanceof JsonObject o ? o : null;
    }

    public static double numberOr(JsonObject root, String key, double fallback) {
        return root != null && root.get(key) instanceof JsonPrimitive p && p.isNumber() ? p.getAsDouble() : fallback;
    }

    public static double required(JsonObject root, JsonObject builtIn, String key) {
        if (root != null && root.get(key) instanceof JsonPrimitive p && p.isNumber()) return p.getAsDouble();
        return num(builtIn, key);
    }

    public static int integerOr(JsonObject root, String key, int fallback) {
        return root != null && root.get(key) instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() : fallback;
    }

    public static int clampedIntOr(JsonObject root, String key, int fallback) {
        double value = numberOr(root, key, Double.NaN);
        return Double.isNaN(value) ? fallback : (int) value;
    }

    public static String stringOr(JsonObject root, String key, String fallback) {
        return root != null && root.get(key) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : fallback;
    }

    public static Boolean boolOr(JsonObject root, String key, Boolean fallback) {
        return root != null && root.get(key) instanceof JsonPrimitive p && p.isBoolean() ? p.getAsBoolean() : fallback;
    }

    public static String primitiveText(JsonObject root, String key) {
        return root != null && root.get(key) instanceof JsonPrimitive p ? p.getAsString() : null;
    }

    public static <E extends Enum<E>> E enumOr(JsonObject root, String key, Class<E> type, E fallback,
                                                Consumer<IllegalArgumentException> badValue) {
        String value = stringOr(root, key, null);
        if (value == null) return fallback;
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            badValue.accept(e);
            return fallback;
        }
    }

    public static UUID uuidOr(JsonObject root, String key, Consumer<IllegalArgumentException> badValue) {
        String value = stringOr(root, key, null);
        if (value == null) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            badValue.accept(e);
            return null;
        }
    }

    public static String nullableText(JsonObject root, String key) {
        JsonElement value = root.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    public static String nonBlankText(JsonObject root, String key, String at) {
        String value = nullableText(root, key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(at + "." + key + " 缺失");
        return value;
    }

    /** 数字，或分布的中心（median / mu / value） */
    public static double centre(JsonObject root, String path) {
        JsonElement e = at(root, path);
        if (e.isJsonPrimitive()) return e.getAsDouble();
        JsonObject d = e.getAsJsonObject();
        for (String c : new String[]{"median", "mu", "value"}) if (d.has(c)) return d.get(c).getAsDouble();
        throw new IllegalArgumentException(where(root) + ": " + path + " has no median / mu / value");
    }

    private static String where(JsonObject root) {
        return root.has("id") && root.get("id").isJsonPrimitive() ? root.get("id").getAsString() : "data";
    }
}
