package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Numeric habit values already resolved for the bot. */
@FunctionalInterface
public interface HabitNumbers {
    double num(String path, double fallback);

    default double required(String path) {
        return num(path, builtInDefault(path));
    }

    static double builtInDefault(String path) {
        Double value = Defaults.VALUES.get(path);
        if (value == null) throw new IllegalArgumentException("no built-in numeric habit " + path);
        return value;
    }

    final class Defaults {
        private Defaults() {}

        private static final Map<String, Double> VALUES = load();

        private static Map<String, Double> load() {
            try (var in = HabitNumbers.class.getResourceAsStream("/fakesoldiers/defaults.json")) {
                JsonObject data = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                var values = new HashMap<String, Double>();
                for (var entry : data.getAsJsonObject("requiredNumericHabits").entrySet()) {
                    JsonElement value = entry.getValue();
                    if (value.isJsonNull()) {
                        value = data.getAsJsonObject("habits");
                        for (String segment : entry.getKey().split("\\.")) {
                            value = value.isJsonArray() ? value.getAsJsonArray().get(Integer.parseInt(segment))
                                    : value.getAsJsonObject().get(segment);
                        }
                        if (value instanceof JsonObject wrapper) value = wrapper.get("value");
                    }
                    values.put(entry.getKey(), value.getAsDouble());
                }
                return Map.copyOf(values);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }
}
