package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内置 kit 追加层按兵种的数据（faction_kits.json 的 fill 段，design/kit_unify_1210.md）：谁加什么、加多少、放主包还是备用盒都在数据里，
 * {@link KitFill} 只按这里的条目跑通用算法。物品写 {@link KitFill.Ops#make} 的键
 */
public final class KitFillRules {
    /** extras 一步：atLeast / ifNone / pickaxe / swapFirst（语义见 kit_unify_1210.md §2.2；count 必填，pickaxe 不用） */
    public record Step(String op, String key, int count, String has, String from) {}

    /** 角色 kit 盒前换件：item 或 potion 相符的那一格换成 to；atLeast &gt; 0 时数量取 max(atLeast, 原数)，0 = 一件（make） */
    public record Swap(String item, String potion, String to, int atLeast) {}

    public record Put(String key, int count) {}

    public record Roles(List<String> boxes, String keepOne, List<Swap> swap, List<Put> main, List<Put> atHand, List<Put> stock) {}

    /** 一套 kit 合并后的追加；supply / supplyIf 按物品 id */
    public record Spec(List<Step> extras, Map<String, Integer> caps, Map<String, Integer> supply, Map<String, Map<String, Integer>> supplyIf, Roles roles) {
        static final Spec NONE = new Spec(List.of(), Map.of(), Map.of(), Map.of(), null);
    }

    private record Rule(List<String> match, List<String> matchKits, Spec part) {}

    public static final KitFillRules EMPTY = new KitFillRules(List.of(), List.of(), Set.of());

    private final List<Rule> rules;
    private final List<String> supplyOrder;
    private final Set<String> kitIds;
    private final Map<String, Spec> resolved = new ConcurrentHashMap<>();

    private KitFillRules(List<Rule> rules, List<String> supplyOrder, Set<String> kitIds) {
        this.rules = rules;
        this.supplyOrder = supplyOrder;
        this.kitIds = kitIds;
    }

    /** 补给轮流的先后（make 的键） */
    public List<String> supplyOrder() {
        return supplyOrder;
    }

    /** kitIds = faction_kits.json kits 段的 id（matchKits 只认这些） */
    public static KitFillRules parse(JsonObject fill, Set<String> kitIds) {
        if (fill == null) return EMPTY;
        List<String> order = strings(fill, "supplyOrder");
        List<Rule> rules = new ArrayList<>();
        for (JsonElement e : fill.getAsJsonArray("rules")) {
            JsonObject r = e.getAsJsonObject();
            List<Step> extras = new ArrayList<>();
            if (r.has("extras")) for (JsonElement s : r.getAsJsonArray("extras")) {
                JsonObject o = s.getAsJsonObject();
                extras.add(new Step(o.get("op").getAsString(), str(o, "key"), o.get("count").getAsInt(), str(o, "has"), str(o, "from")));
            }
            Map<String, Map<String, Integer>> supplyIf = new LinkedHashMap<>();
            if (r.has("supplyIf")) for (var t : r.getAsJsonObject("supplyIf").entrySet()) supplyIf.put(t.getKey(), counts(t.getValue().getAsJsonObject()));
            rules.add(new Rule(strings(r, "match"), strings(r, "matchKits"), new Spec(List.copyOf(extras), counts(r.getAsJsonObject("cap")),
                    counts(r.getAsJsonObject("supply")), supplyIf, r.has("roles") ? roles(r.getAsJsonObject("roles")) : null)));
        }
        return new KitFillRules(List.copyOf(rules), List.copyOf(order), Set.copyOf(kitIds));
    }

    private static Roles roles(JsonObject o) {
        List<Swap> swap = new ArrayList<>();
        if (o.has("swap")) for (JsonElement e : o.getAsJsonArray("swap")) {
            JsonObject s = e.getAsJsonObject();
            swap.add(new Swap(str(s, "item"), str(s, "potion"), s.get("to").getAsString(), s.get("atLeast").getAsInt()));
        }
        return new Roles(strings(o, "boxes"), str(o, "keepOne"), List.copyOf(swap), puts(o, "main"), puts(o, "atHand"), puts(o, "stock"));
    }

    /** 这套 kit 命中的条目按数据顺序合并：extras 接上、cap 覆盖、supply 取大、roles 至多一条 */
    public Spec of(String id) {
        if (id == null) return Spec.NONE;
        return resolved.computeIfAbsent(id, this::merge);
    }

    private Spec merge(String id) {
        List<Step> extras = new ArrayList<>();
        Map<String, Integer> caps = new LinkedHashMap<>(), supply = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> supplyIf = new LinkedHashMap<>();
        Roles roles = null;
        for (Rule r : rules) {
            if (!matches(r.match(), id) && !(kitIds.contains(id) && matches(r.matchKits(), id))) continue;
            Spec p = r.part();
            extras.addAll(p.extras());
            caps.putAll(p.caps());
            p.supply().forEach((k, v) -> supply.merge(k, v, Math::max));
            p.supplyIf().forEach((t, m) -> m.forEach((k, v) -> supplyIf.computeIfAbsent(t, x -> new LinkedHashMap<>()).merge(k, v, Math::max)));
            if (p.roles() != null) {
                if (roles != null) throw new IllegalStateException("faction_kits.json fill: " + id + " matches two roles rules");
                roles = p.roles();
            }
        }
        return new Spec(List.copyOf(extras), caps, supply, supplyIf, roles);
    }

    /** 模式：* = 全部；以 * 结尾 = 前缀；否则整串相等 */
    static boolean matches(List<String> patterns, String id) {
        for (String p : patterns)
            if (p.equals("*") || p.endsWith("*") && id.startsWith(p.substring(0, p.length() - 1)) || p.equals(id)) return true;
        return false;
    }

    /** 物品 id 是否符合 has 模式（*_axe = 后缀；否则相等） */
    static boolean itemMatches(String pattern, String item) {
        return pattern.startsWith("*") ? item.endsWith(pattern.substring(1)) : pattern.equals(item);
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) ? o.get(k).getAsString() : null;
    }

    private static List<String> strings(JsonObject o, String k) {
        List<String> out = new ArrayList<>();
        if (o.has(k)) for (JsonElement e : o.getAsJsonArray(k)) out.add(e.getAsString());
        return List.copyOf(out);
    }

    private static Map<String, Integer> counts(JsonObject o) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (o != null) for (var e : o.entrySet()) if (!e.getKey().startsWith("_")) out.put(e.getKey(), e.getValue().getAsInt());
        return out;
    }

    private static List<Put> puts(JsonObject o, String k) {
        List<Put> out = new ArrayList<>();
        if (o.has(k)) for (JsonElement e : o.getAsJsonArray(k)) out.add(new Put(e.getAsJsonArray().get(0).getAsString(), e.getAsJsonArray().get(1).getAsInt()));
        return List.copyOf(out);
    }
}
