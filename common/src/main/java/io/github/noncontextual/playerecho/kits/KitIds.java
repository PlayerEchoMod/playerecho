package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置键的写法与旧键别名（ontology §2、§2.2）：别名表在 key_aliases.json，按类型分表，只在同类型里查。
 * 存档、数据包、分享包里的旧键由 migrate 包在读入时改写一次；运行时只有按引用查目录（PresetCatalog、命令里写的 kit 名）还认别名
 * 键 = preset:&lt;第二段&gt;:&lt;XXX&gt;.&lt;Y&gt;（第二段 person / troop / mctiers）或保留键 preset:neutral、preset:dev_leader；这里的 id 都不带 preset:
 */
public final class KitIds {
    public static final String PERSON = io.github.noncontextual.playerecho.brain.data.PresetAccounts.PERSON, TROOP = "troop:", MCTIERS = "mctiers:", PRESET = "preset:";

    public enum Type {
        KIT("kit"), BOT("bot"), STYLE("style"), PROFICIENCY("proficiency"), NAMING("naming");

        public final String key;

        Type(String key) { this.key = key; }
    }

    private static final Map<Type, Map<String, String>> ALIASES = load();
    /** rc.4 army = none 的召唤名（小写）→ 改为独立生成的 Bot：/pecho summon Wemmbu 这类命令别名（protocols_1217 §7） */
    private static final JsonObject SUMMON_BOTS = summonBots();

    private KitIds() {}

    private static Map<Type, Map<String, String>> load() {
        try (var in = KitIds.class.getResourceAsStream("/fakesoldiers/key_aliases.json")) {
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            Map<Type, Map<String, String>> out = new EnumMap<>(Type.class);
            for (Type t : Type.values()) {
                Map<String, String> m = new LinkedHashMap<>();
                root.getAsJsonObject(t.key).entrySet().forEach(e -> m.put(e.getKey(), e.getValue().getAsString()));
                out.put(t, java.util.Collections.unmodifiableMap(m));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("key_aliases.json", e);
        }
    }

    /** name_rules.json 原文：army.NameRules 解析成规则，kits 与迁移层只读名字池，不依赖 army。只读，要改先 deepCopy */
    private static final JsonObject NAME_RULES = nameRulesJson();

    private static JsonObject nameRulesJson() {
        try (var in = KitIds.class.getResourceAsStream("/fakesoldiers/name_rules.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new IllegalStateException("name_rules.json", e);
        }
    }

    public static JsonObject nameRules() {
        return NAME_RULES;
    }

    /** 内置名字池（gen = pool）里的全部名字 */
    public static java.util.Set<String> poolNames() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (var e : nameRules().entrySet())
            if (e.getValue() instanceof JsonObject rule && rule.get("names") instanceof JsonObject names && names.get("p") instanceof JsonObject p) out.addAll(p.keySet());
        return out;
    }

    private static JsonObject summonBots() {
        try (var in = KitIds.class.getResourceAsStream("/fakesoldiers/key_aliases.json")) {
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            return root.has("summonBots") ? root.getAsJsonObject("summonBots") : new JsonObject();
        } catch (Exception e) {
            throw new IllegalStateException("key_aliases.json", e);
        }
    }

    /** Bot 引用（preset:&lt;XXX&gt;.&lt;Y&gt;，旧键先换成现行键）→ 家族 XXX；null 为 null */
    public static String botFamily(String botRef) {
        if (botRef == null) return null;
        String id = botRef.startsWith(PRESET) ? botRef.substring(PRESET.length()) : botRef;
        return family(canonical(Type.BOT, id));
    }

    /** 召唤名（Wemmbu、FlameFrags 及其别名，不分大小写）→ 独立生成的 Bot；没有为 null */
    public static String summonBot(String name) {
        JsonObject m = SUMMON_BOTS;
        String key = name == null ? null : name.toLowerCase(java.util.Locale.ROOT);
        return key != null && m.has(key) ? m.get(key).getAsString() : null;
    }

    public static java.util.Set<String> summonBotNames() {
        return SUMMON_BOTS.keySet();
    }

    /** 一类的别名表（旧 id → 现行 id，都不带 preset:） */
    public static Map<String, String> aliases(Type type) {
        return ALIASES.get(type);
    }

    /** 不带 preset: 的 id：旧键换成现行键，其余原样（kit 先套前缀规则） */
    public static String canonical(Type type, String id) {
        if (id == null) return null;
        if (type == Type.KIT) id = prefixRule(id);
        // 旧键表先查：person:_________ 既是旧键也是账号名，按账号名只换得到家族 person:underscore，不是 Bot
        if ((type == Type.KIT || type == Type.BOT) && id.startsWith(PERSON) && !ALIASES.get(type).containsKey(id)) id = PresetDefs.originalId(id);
        return ALIASES.get(type).getOrDefault(id, id);
    }

    /** 完整引用：preset:&lt;旧键&gt; 换成 preset:&lt;现行键&gt;；打法另认旧存档的三段地址（不带 preset:、形如 null/spoke/soldier）；custom: 与数据包引用原样 */
    public static String ref(Type type, String ref) {
        if (ref == null) return null;
        if (ref.startsWith(PRESET)) {
            String id = ref.substring(PRESET.length());
            String now = canonical(type, id);
            return now.equals(id) ? ref : PRESET + now;
        }
        if (type == Type.STYLE && ref.indexOf(':') < 0 && ref.indexOf('/') > 0 && ALIASES.get(type).containsKey(ref)) return PRESET + ALIASES.get(type).get(ref);
        return ref;
    }

    private static String prefixRule(String id) {
        if (id.startsWith("fac:") || id.startsWith("char:")) return PERSON + id.substring(id.indexOf(':') + 1);
        if (id.startsWith("jamato:")) return "null:" + id.substring("jamato:".length()) + ".jamato";
        return id;
    }

    /** XXX.Y 的 XXX（连同第二段）：person:SpokeIsHere.null_leader → person:SpokeIsHere；没有点原样 */
    public static String family(String id) {
        return io.github.noncontextual.playerecho.brain.data.PresetAccounts.family(id);
    }

    /** 第二段（person / troop / mctiers）；保留键与数据包、自建为 null */
    public static String group(String id) {
        if (id == null) return null;
        for (String g : List.of(PERSON, TROOP, MCTIERS)) if (id.startsWith(g)) return g.substring(0, g.length() - 1);
        return null;
    }
}
