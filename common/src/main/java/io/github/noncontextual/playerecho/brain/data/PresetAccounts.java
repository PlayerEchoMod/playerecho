package io.github.noncontextual.playerecho.brain.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

// identity_i18n_1223
public final class PresetAccounts {
    private PresetAccounts() {}

    public static final String PERSON = "person:";
    private static final JsonObject DATA = load();
    private record Accounts(Map<String, String> names, Map<String, String> keys, Map<String, String> ids) {}
    private static final Accounts ACCOUNTS = accounts();

    /** identity_i18n_1223 */
    private static Accounts accounts() {
        var names = new HashMap<String, String>();
        var keys = new HashMap<String, String>();
        var ids = new HashMap<String, String>();
        DATA.getAsJsonObject("bots").entrySet().forEach(e -> {
            String id = e.getKey();
            if (!id.startsWith(PERSON)) return;
            String prefix = family(id);
            String family = prefix.substring(PERSON.length());
            JsonObject bot = e.getValue().getAsJsonObject();
            String nick = bot.has("nick") ? bot.get("nick").getAsString() : family;
            bind(names, family.toLowerCase(Locale.ROOT), nick);
            bind(keys, nick.toLowerCase(Locale.ROOT), family.toLowerCase(Locale.ROOT));
            if (!family.equals(nick)) {
                bind(ids, PERSON + nick, prefix);
                bind(ids, PERSON + nick + id.substring(prefix.length()), id);
            }
        });
        return new Accounts(Map.copyOf(names), Map.copyOf(keys), Map.copyOf(ids));
    }

    private static void bind(Map<String, String> map, String key, String value) {
        String previous = map.putIfAbsent(key, value);
        if (previous != null && !previous.equals(value)) throw new IllegalStateException("Conflicting account: " + key);
    }

    public static String originalId(String id) {
        return ACCOUNTS.ids.getOrDefault(id, id);
    }

    public static String accountName(String key) {
        return ACCOUNTS.names.getOrDefault(key.toLowerCase(Locale.ROOT), key);
    }

    public static String accountKey(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return ACCOUNTS.keys.getOrDefault(lower, lower);
    }

    public static String family(String id) {
        if (id == null) return null;
        int colon = id.indexOf(':'), dot = id.indexOf('.', colon + 1);
        return dot < 0 ? id : id.substring(0, dot);
    }

    public static JsonObject definitions() {
        return DATA.deepCopy();
    }

    private static JsonObject load() {
        try (var in = PresetAccounts.class.getResourceAsStream("/fakesoldiers/presets.json");
             var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (Exception e) {
            throw new IllegalStateException("presets.json", e);
        }
    }
}
