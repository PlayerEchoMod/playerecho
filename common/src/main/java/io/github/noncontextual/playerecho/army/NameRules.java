package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.PlayerNames;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** 昵称规则表（design/player_layer_1213.md §2b，数据 fakesoldiers/name_rules.json） */
public final class NameRules {
    private NameRules() {}

    public static final String DEFAULT = "alnum";
    private static final int POOL_BASE = 13;
    /** names 写这个 = Wraith 名字池 */
    public static final String WRAITH_POOL = "@wraith";

    public sealed interface Rule {}

    /** underscore = null：不换下划线 */
    public record Chars(String chars, Dist length, Dist underscore) implements Rule {}

    public record Letters() implements Rule {}

    /** names = 按权重抽的名字（categorical），null = Wraith 名字池（Kits.wraithNames，随 kit 数据变，等权） */
    public record Pool(Choice names) implements Rule {}

    public record Smp() implements Rule {}

    private static Map<String, Rule> rules;

    public static synchronized Map<String, Rule> rules() {
        if (rules == null) {
            try (var in = NameRules.class.getResourceAsStream("/fakesoldiers/name_rules.json")) {
                rules = parse(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
            } catch (Exception e) {
                throw new IllegalStateException("name_rules.json", e);
            }
        }
        return rules;
    }

    static Map<String, Rule> parse(JsonObject root) {
        Map<String, Rule> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            if (e.getKey().startsWith("_")) continue;
            out.put(e.getKey(), rule(e.getKey(), e.getValue().getAsJsonObject()));
        }
        if (!(out.get(DEFAULT) instanceof Chars)) throw new IllegalArgumentException("name_rules: " + DEFAULT + " must be a chars rule");
        return Map.copyOf(out);
    }

    static Rule rule(String id, JsonObject o) {
        String gen = o.get("gen").getAsString();
        return switch (gen) {
            case "chars" -> {
                String chars = o.get("chars").getAsString();
                if (chars.isEmpty() || !chars.chars().allMatch(c -> PlayerNames.encodable(String.valueOf((char) c)))) throw new IllegalArgumentException("name_rules." + id + ": chars");
                yield new Chars(chars, DistJson.parse(o.get("length")), o.has("underscoreRate") ? DistJson.parse(o.get("underscoreRate")) : null);
            }
            case "letters" -> new Letters();
            case "pool" -> {
                JsonElement n = o.get("names");
                if (n != null && n.isJsonPrimitive() && n.getAsString().equals(WRAITH_POOL)) yield new Pool(null);
                if (!DistJson.isCategorical(n)) throw new IllegalArgumentException("name_rules." + id + ": names must be @wraith or a categorical");
                Choice names = Choice.parse(n);
                for (String name : names.labels())
                    if (name.isEmpty() || !PlayerNames.encodable(name)) throw new IllegalArgumentException("name_rules." + id + ".names: " + name);
                yield new Pool(names);
            }
            case "smp" -> new Smp();
            default -> throw new IllegalArgumentException("name_rules." + id + ": unknown gen " + gen);
        };
    }

    public static Rule get(String id) {
        Rule r = id == null ? null : rules().get(id);
        return r != null ? r : rules().get(DEFAULT);
    }

    static String fresh(Predicate<String> taken, Rule rule, Rng rng) {
        Predicate<String> no = n -> taken.test(n) || SquadPersons.fixedName(n);
        if (rule instanceof Letters) return CommanderLetters.pick(no, rng);
        for (int attempt = 0; ; attempt++) {
            String name = draw(rule, rng, attempt);
            if (!name.isEmpty() && !no.test(name)) return name;
        }
    }

    static String draw(Rule rule, Rng rng, int attempt) {
        return switch (rule) {
            case Chars c -> {
                int len = Math.max(1, Math.min(PlayerNames.MAX_LENGTH, (int) Math.round(c.length().sample(rng))));
                StringBuilder sb = new StringBuilder(len);
                for (int i = 0; i < len; i++) {
                    boolean under = c.underscore() != null && c.underscore().sample(rng) >= 0.5;
                    sb.append(under ? '_' : c.chars().charAt(rng.nextInt(c.chars().length())));
                }
                yield sb.toString();
            }
            case Pool p -> {
                List<String> wraith = p.names() == null ? Kits.wraithNames() : null;
                if (wraith != null && wraith.isEmpty()) yield draw(get(DEFAULT), rng, attempt);
                int size = wraith != null ? wraith.size() : p.names().labels().size();
                String base = wraith != null ? wraith.get(rng.nextInt(size)) : p.names().draw(rng);
                StringBuilder sb = new StringBuilder(base.length() > POOL_BASE ? base.substring(0, POOL_BASE) : base);
                // 池里的名字先各试一轮（随机抽，可能重复），之后加 1–3 位数字后缀
                if (attempt >= size) sb.append(rng.nextInt((int) Math.pow(10, Math.min(3, 1 + attempt / size))));
                yield sb.toString();
            }
            case Smp s -> SmpNames.next(rng);
            case Letters l -> throw new IllegalStateException("letters is drawn by CommanderLetters");
        };
    }
}
