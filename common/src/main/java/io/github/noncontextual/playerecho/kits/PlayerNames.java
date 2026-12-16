package io.github.noncontextual.playerecho.kits;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class PlayerNames {
    public static final int MAX_LENGTH = 16;
    private static final Pattern INVALID_CHARACTERS = Pattern.compile("[^A-Za-z0-9_]");

    private PlayerNames() {}

    public static boolean encodable(String name) {
        return name != null && !name.isEmpty() && name.length() <= MAX_LENGTH && !INVALID_CHARACTERS.matcher(name).find();
    }

    static Map<String, String> aliases(Collection<String> names) {
        Set<String> taken = new HashSet<>();
        for (String name : names) if (encodable(name)) taken.add(key(name));
        Map<String, String> aliases = new HashMap<>();
        names.stream().filter(name -> !encodable(name))
                .sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()))
                .forEach(name -> aliases.computeIfAbsent(key(name), ignored -> {
                    String alias = available(name, taken);
                    taken.add(key(alias));
                    return alias;
                }));
        return Map.copyOf(aliases);
    }

    static String available(String name, Set<String> taken) {
        String stem = INVALID_CHARACTERS.matcher(name).replaceAll("");
        if (stem.isEmpty()) stem = "Bot";
        String alias = prefix(stem, MAX_LENGTH);
        for (int i = 1; taken.contains(key(alias)); i++) {
            String suffix = Integer.toString(i);
            alias = prefix(stem, MAX_LENGTH - suffix.length()) + suffix;
        }
        return alias;
    }

    private static String prefix(String stem, int length) {
        return stem.substring(0, Math.min(stem.length(), length));
    }

    static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    // Source-file entry point for tools/vexbot/import.py. Output follows the order of stdin.
    public static void main(String[] args) throws IOException {
        try (var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            var names = reader.lines().toList();
            var aliases = aliases(names);
            for (String name : names) System.out.println(aliases.getOrDefault(key(name), name));
        }
    }
}
