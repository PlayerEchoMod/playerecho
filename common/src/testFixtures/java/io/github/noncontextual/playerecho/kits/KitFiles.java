package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 内置 kit 文件的内容，不经开服解码：一行一组物品，潜影盒里的也列出来 */
public final class KitFiles {
    private KitFiles() {}

    /** slot = 所在的格（盒里的 = 盒所在的格）；tool = 本模组道具的名字 */
    public record Row(int slot, boolean boxed, String id, String tool, int count, JsonObject components) {
        public boolean is(String item) { return ("minecraft:" + item).equals(id); }
        public JsonObject component(String name) { return components.getAsJsonObject("minecraft:" + name); }
        public String potion() {
            return component("potion_contents") == null || !component("potion_contents").has("potion") ? null : component("potion_contents").get("potion").getAsString();
        }
    }

    public static List<String> ids() { return List.copyOf(BuiltinKits.rows().keySet()); }

    public static String text(String id) {
        var row = BuiltinKits.row(id);
        return new TreeMap<>(row.def().items()) + "|" + (row.def().ender() == null ? null : new TreeMap<>(row.def().ender())) + "|" + row.supply();
    }

    public static List<Row> items(String id) { return rows(BuiltinKits.row(id).def().items()); }

    public static List<Row> ender(String id) { return rows(BuiltinKits.row(id).def().ender()); }

    public static List<Row> main(String id) { return items(id).stream().filter(r -> !r.boxed() && r.slot() < 36).toList(); }

    private static List<Row> rows(Map<Integer, JsonObject> slots) {
        List<Row> out = new ArrayList<>();
        if (slots != null) new TreeMap<>(slots).forEach((slot, item) -> add(out, slot, false, item));
        return out;
    }

    private static String tool(JsonObject item, JsonObject components) {
        if (item.has("tool")) return item.get("tool").getAsString();
        return components.get("minecraft:custom_data") instanceof JsonObject data && data.has("playerecho_orbital_cannon")
                ? data.get("playerecho_orbital_cannon").getAsString() : null;
    }

    private static void add(List<Row> out, int slot, boolean boxed, JsonObject item) {
        JsonObject components = item.has("components") ? item.getAsJsonObject("components") : new JsonObject();
        out.add(new Row(slot, boxed, item.has("id") ? item.get("id").getAsString() : null, tool(item, components),
                item.has("count") ? item.get("count").getAsInt() : 1, components));
        if (components.get("minecraft:container") instanceof JsonArray box)
            for (var e : box) add(out, slot, true, e.getAsJsonObject().getAsJsonObject("item"));
    }

    /** 写回 kit 文件的内容（核对读进来的没丢东西） */
    public static JsonObject encode(KitProtocol.KitDef def) {
        JsonObject o = new JsonObject(), names = new JsonObject();
        def.header().names().forEach(names::addProperty);
        o.addProperty("format", KitProtocol.FORMAT);
        if (names.size() > 1) o.add("name", names);
        else o.addProperty("name", def.name());
        if (def.base() != null) o.addProperty("base", def.base());
        o.add("items", slots(def.items()));
        if (def.ender() != null) o.add("ender", slots(def.ender()));
        if (def.icon() != null) o.add("icon", def.icon().deepCopy());
        if (def.group() != null) o.addProperty("group", def.group());
        if (def.era() != null) o.addProperty("era", def.era());
        JsonArray tags = new JsonArray(), include = new JsonArray(), modifiers = new JsonArray();
        def.tags().forEach(tags::add);
        def.include().forEach(include::add);
        def.modifiers().forEach(m -> modifiers.add(m.deepCopy()));
        if (!tags.isEmpty()) o.add("tags", tags);
        if (!include.isEmpty()) o.add("include", include);
        if (!modifiers.isEmpty()) o.add("modifiers", modifiers);
        return o;
    }

    private static JsonObject slots(Map<Integer, JsonObject> slots) {
        JsonObject o = new JsonObject();
        slots.forEach((k, v) -> o.add(Integer.toString(k), v.deepCopy()));
        return o;
    }
}
