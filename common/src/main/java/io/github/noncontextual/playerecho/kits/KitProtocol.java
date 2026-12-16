package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.Reader;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * PlayerEcho 1.0.0 Kit 对外数据协议编解码与校验器（docs/design/kit_protocol_1215.md，format: 1）。
 * 保持纯 JSON 规则，不碰 Minecraft 服务端状态，供数据包加载、导出写入与单测共用。
 */
public final class KitProtocol {
    public static final int FORMAT = 1;
    public static final int INV_SLOTS = 41, ENDER_SLOTS = 27;
    private static final Pattern SLOT_KEY = Pattern.compile("0|[1-9][0-9]*");
    static final Pattern NS_PATH = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_.-]+(?:/[a-z0-9_.-]+)*");
    private static final Set<String> SPECIAL_NS = Set.of("preset", "custom", "local", "unresolved");
    private static final Set<String> KIT_FIELDS = Set.of("format", "name", "items", "ender", "base", "include", "modifiers", "icon", "group", "era", "tags");
    private static final Set<String> RULE_FIELDS = Set.of("format", "name", "modifiers");

    private KitProtocol() {}

    public static final class Diagnostic extends IllegalArgumentException {
        public final String code, path;

        public Diagnostic(String code, String path, String reason) {
            super(path + " [" + code + "] " + reason);
            this.code = code;
            this.path = path;
        }
    }

    /** 严格读取，避免 JsonObject 覆盖同名字段后才做校验。Reader 由调用方关闭。 */
    public static JsonObject read(Reader source) {
        JsonReader reader = new JsonReader(source);
        reader.setStrictness(Strictness.STRICT);
        try {
            JsonElement value = read(reader, 0);
            if (reader.peek() != JsonToken.END_DOCUMENT || !(value instanceof JsonObject root))
                throw new Diagnostic("FORMAT", "$", "须为单个 JSON 对象");
            return root;
        } catch (IOException | NumberFormatException ex) {
            throw new Diagnostic("FORMAT", reader.getPath(), ex.getMessage());
        }
    }

    private static JsonElement read(JsonReader reader, int depth) throws IOException {
        if (depth > 512) throw new Diagnostic("FORMAT", reader.getPath(), "JSON 嵌套过深");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                var obj = new JsonObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (obj.has(key)) throw new Diagnostic("FORMAT", reader.getPath(), "重复字段");
                    obj.add(key, read(reader, depth + 1));
                }
                reader.endObject();
                yield obj;
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                var arr = new JsonArray();
                while (reader.hasNext()) arr.add(read(reader, depth + 1));
                reader.endArray();
                yield arr;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NUMBER -> new JsonPrimitive(new java.math.BigDecimal(reader.nextString()));
            case NULL -> { reader.nextNull(); yield com.google.gson.JsonNull.INSTANCE; }
            default -> throw new Diagnostic("FORMAT", reader.getPath(), "缺少 JSON 值");
        };
    }

    public record KitDef(String name, String base, Map<Integer, JsonObject> items, Map<Integer, JsonObject> ender,
                         List<String> include, List<JsonObject> modifiers, JsonObject icon, String group, String era, List<String> tags) {
        public KitDef {
            items = Collections.unmodifiableMap(new TreeMap<>(items));
            ender = ender == null ? null : Collections.unmodifiableMap(new TreeMap<>(ender));
            include = List.copyOf(include);
            modifiers = List.copyOf(modifiers);
            tags = List.copyOf(new LinkedHashSet<>(tags));
        }
    }

    public record Rules(String name, List<JsonObject> modifiers) {}

    public static KitDef decodeKit(JsonObject root, boolean publicScope) {
        checkHeader(root);
        checkUnknown(root, KIT_FIELDS, "$");
        String base = root.has("base") ? ref(root.get("base"), "$.base", publicScope) : null;
        var items = decodeSlots(root.get("items"), "$.items", INV_SLOTS, base == null);
        var ender = !root.has("ender") || root.get("ender").isJsonNull()
                ? null : decodeSlots(root.get("ender"), "$.ender", ENDER_SLOTS, false);
        var include = new ArrayList<String>();
        for (JsonElement entry : array(root, "include")) include.add(ref(entry, "$.include[" + include.size() + "]", publicScope));
        var tags = new ArrayList<String>();
        for (JsonElement e : array(root, "tags")) tags.add(string(e, "$.tags[" + tags.size() + "]"));
        JsonObject icon = root.has("icon") ? decodeItem(root.get("icon"), "$.icon", true) : null;
        return new KitDef(root.get("name").getAsString(), base, items, ender, include, modifiers(root), icon,
                root.has("group") ? string(root.get("group"), "$.group") : null,
                root.has("era") ? string(root.get("era"), "$.era") : null, tags);
    }

    public static Rules decodeRules(JsonObject root) {
        checkHeader(root);
        checkUnknown(root, RULE_FIELDS, "$");
        if (!root.has("modifiers")) throw new Diagnostic("FORMAT", "$.modifiers", "规则包缺少 modifiers");
        return new Rules(root.get("name").getAsString(), modifiers(root));
    }

    private static List<JsonObject> modifiers(JsonObject root) {
        var result = new ArrayList<JsonObject>();
        for (JsonElement e : array(root, "modifiers")) {
            String path = "$.modifiers[" + result.size() + "]";
            if (!(e instanceof JsonObject obj)) throw new Diagnostic("FORMAT", path, "修正须为对象");
            KitModifier.check(obj, path);
            result.add(obj.deepCopy());
        }
        return List.copyOf(result);
    }

    private static JsonArray array(JsonObject root, String key) {
        if (!root.has(key)) return new JsonArray();
        if (root.get(key) instanceof JsonArray a) return a;
        throw new Diagnostic("FORMAT", "$." + key, "须为数组");
    }

    static String string(JsonElement e, String path) {
        if (e instanceof JsonPrimitive p && p.isString()) return p.getAsString();
        throw new Diagnostic("FORMAT", path, "须为字符串");
    }

    private static String ref(JsonElement e, String path, boolean publicScope) {
        String value = decodeRef(e, path, publicScope);
        if (value.equals("preset:" + Kits.DEV_LEADER)) throw new Diagnostic("SCOPE", path, "不可引用玩家专用套装");
        return value;
    }

    public static JsonObject encodeKit(KitDef def) {
        JsonObject o = new JsonObject();
        o.addProperty("format", FORMAT);
        o.addProperty("name", def.name());
        if (def.base() != null) o.addProperty("base", def.base());
        o.add("items", encodeSlots(def.items()));
        if (def.ender() != null) o.add("ender", encodeSlots(def.ender()));
        if (def.icon() != null) o.add("icon", def.icon().deepCopy());
        if (def.group() != null) o.addProperty("group", def.group());
        if (def.era() != null) o.addProperty("era", def.era());
        putStrings(o, "tags", def.tags());
        putStrings(o, "include", def.include());
        if (!def.modifiers().isEmpty()) {
            JsonArray arr = new JsonArray();
            def.modifiers().forEach(m -> arr.add(m.deepCopy()));
            o.add("modifiers", arr);
        }
        return o;
    }

    private static void putStrings(JsonObject o, String key, List<String> values) {
        if (values.isEmpty()) return;
        var array = new JsonArray();
        values.forEach(array::add);
        o.add(key, array);
    }

    /** 先合并底稿，保留父级、引入规则包、本地的执行顺序。所有抽样都留到实例化。 */
    public static KitDef resolve(String id, Function<String, KitDef> kits, Function<String, Rules> rules) {
        var seen = new LinkedHashSet<String>();
        var chain = new ArrayList<KitDef>();
        for (String key = id; key != null; ) {
            if (!seen.add(key) || seen.size() > 4 && !key.startsWith("preset:"))
                throw new Diagnostic("DEPTH", "$.base", "继承成环或超过三层：" + key);
            KitDef kit = kits.apply(key);
            if (kit == null) throw new Diagnostic("FORMAT", "$.base", "找不到 Kit：" + key);
            chain.add(kit);
            key = kit.base();
        }
        var items = new TreeMap<Integer, JsonObject>();
        Map<Integer, JsonObject> ender = null;
        var steps = new ArrayList<JsonObject>();
        for (KitDef k : chain.reversed()) {
            k.items().forEach((slot, item) -> items.put(slot, item.deepCopy()));
            if (k.ender() != null) ender = encodeCopy(k.ender());
            for (String key : k.include()) {
                Rules pack = rules.apply(key);
                if (pack == null) throw new Diagnostic("FORMAT", "$.include", "找不到规则包：" + key);
                pack.modifiers().forEach(m -> steps.add(m.deepCopy()));
            }
            k.modifiers().forEach(m -> steps.add(m.deepCopy()));
        }
        KitDef leaf = chain.getFirst();
        return new KitDef(leaf.name(), null, items, ender, List.of(), steps, leaf.icon() == null ? null : leaf.icon().deepCopy(),
                leaf.group(), leaf.era(), leaf.tags());
    }

    private static Map<Integer, JsonObject> encodeCopy(Map<Integer, JsonObject> slots) {
        var copy = new TreeMap<Integer, JsonObject>();
        slots.forEach((i, value) -> copy.put(i, value.deepCopy()));
        return copy;
    }

    private static boolean hasToken(JsonElement e) {
        if (e instanceof JsonArray a) {
            for (var child : a) if (hasToken(child)) return true;
        } else if (e instanceof JsonObject obj) {
            for (var field : obj.entrySet()) {
                if (TOKEN_KEYS.contains(field.getKey()) || hasToken(field.getValue())) return true;
            }
        }
        return false;
    }

    private static final Set<String> TOKEN_KEYS = Set.of("null_totem", "playerecho_token", "playerecho_army",
            "null_token", "playerecho:token", "pe_token", "totem_of_dev");

    public static String checkKitRef(String ref, boolean publicScope, boolean botUse) {
        String out = decodeRef(new JsonPrimitive(ref), "$.kit", publicScope);
        if (botUse && ("preset:" + Kits.DEV_LEADER).equals(out))
            throw new Diagnostic("SCOPE", "$.kit", "preset:dev_leader 仅供玩家领取，不可用于 Bot 或编队");
        return out;
    }

    private static void checkHeader(JsonObject root) {
        if (!(root.get("format") instanceof JsonPrimitive fp) || !fp.isNumber())
            throw new Diagnostic("FORMAT", "$.format", "缺少 format 整数");
        double v = fp.getAsDouble();
        if (v != FORMAT) throw new Diagnostic("FORMAT", "$.format", "只支持 format 1，收到 " + fp);
        if (!(root.get("name") instanceof JsonPrimitive np) || !np.isString())
            throw new Diagnostic("FORMAT", "$.name", "name 须为字符串");
        String name = np.getAsString();
        if (name.isBlank() || name.codePointCount(0, name.length()) > 50 || name.indexOf('§') >= 0 || name.chars().anyMatch(Character::isISOControl))
            throw new Diagnostic("FORMAT", "$.name", "name 须为 1–50 非空白字符且不含控制字符或 §");
    }

    static void checkUnknown(JsonObject o, Set<String> allowed, String path) {
        for (String k : o.keySet()) if (!allowed.contains(k)) throw new Diagnostic("FORMAT", path + "." + k, "未知字段：" + k);
    }

    private static Map<Integer, JsonObject> decodeSlots(JsonElement el, String path, int limit, boolean required) {
        if (el == null) {
            if (required) throw new Diagnostic("FORMAT", path, "缺少必填字段");
            return Map.of();
        }
        if (!(el instanceof JsonObject obj)) throw new Diagnostic("FORMAT", path, "槽位表须为对象");
        Map<Integer, JsonObject> out = new TreeMap<>();
        for (var e : obj.entrySet()) {
            int slot = parseSlot(e.getKey(), path, limit);
            out.put(slot, decodeItem(e.getValue(), path + "[" + slot + "]", false));
        }
        return out;
    }

    static JsonObject decodeItem(JsonElement el, String path, boolean icon) {
        if (!(el instanceof JsonObject obj)) throw new Diagnostic("FORMAT", path, "物品须为对象");
        for (String k : obj.keySet())
            if (!List.of("id", "count", "components").contains(k)) throw new Diagnostic("FORMAT", path + "." + k, "物品含未知字段：" + k);
        if (!(obj.get("id") instanceof JsonPrimitive idP) || !idP.isString() || !NS_PATH.matcher(idP.getAsString()).matches())
            throw new Diagnostic("ITEM", path + ".id", "物品 id 非法");
        if (obj.has("count")) {
            if (!(obj.get("count") instanceof JsonPrimitive cp) || !cp.isNumber()) throw new Diagnostic("ITEM", path + ".count", "count 须为整数");
            double n = cp.getAsDouble();
            if (n != Math.rint(n) || n < 1 || n > 99 || (icon && n != 1)) throw new Diagnostic("ITEM", path + ".count", "count 超出范围");
        }
        if (obj.has("components")) {
            if (!(obj.get("components") instanceof JsonObject comp)) throw new Diagnostic("COMPONENT", path + ".components", "components 须为对象");
            if (hasToken(comp))
                throw new Diagnostic("TOKEN", path + ".components", "普通 Kit 禁止夹带首领信物或 Dev 图腾");
        }
        return obj.deepCopy();
    }

    private static int parseSlot(String key, String path, int limit) {
        if (!SLOT_KEY.matcher(key).matches()) throw new Diagnostic("SLOT", path + "." + key, "非法槽位键（禁止前导零）：" + key);
        int slot;
        try {
            slot = Integer.parseInt(key);
        } catch (NumberFormatException e) {
            throw new Diagnostic("SLOT", path + "." + key, "槽位越界：" + key);
        }
        if (slot < 0 || slot >= limit) throw new Diagnostic("SLOT", path + "." + key, "槽位越界：" + slot);
        return slot;
    }

    private static String decodeRef(JsonElement el, String path, boolean publicScope) {
        if (!(el instanceof JsonPrimitive p) || !p.isString()) throw new Diagnostic("FORMAT", path, "引用须为字符串");
        String ref = p.getAsString();
        if (ref.startsWith("preset:")) {
            String rest = ref.substring("preset:".length());
            if (rest.isEmpty() || rest.startsWith("custom:")) throw new Diagnostic("FORMAT", path, "非法预设引用：" + ref);
            return ref;
        }
        if (ref.startsWith("custom:")) {
            if (publicScope) throw new Diagnostic("SCOPE", path, "数据包或地图命令禁止引用私有编号：" + ref);
            String num = ref.substring("custom:".length());
            if (!SLOT_KEY.matcher(num).matches() || num.equals("0")) throw new Diagnostic("FORMAT", path, "非法自建编号：" + ref);
            return ref;
        }
        int colon = ref.indexOf(':');
        if (colon <= 0 || !NS_PATH.matcher(ref).matches() || SPECIAL_NS.contains(ref.substring(0, colon)))
            throw new Diagnostic("FORMAT", path, "非法资源引用：" + ref);
        return ref;
    }

    private static JsonObject encodeSlots(Map<Integer, JsonObject> slots) {
        JsonObject o = new JsonObject();
        slots.forEach((k, v) -> o.add(Integer.toString(k), v.deepCopy()));
        return o;
    }
}
