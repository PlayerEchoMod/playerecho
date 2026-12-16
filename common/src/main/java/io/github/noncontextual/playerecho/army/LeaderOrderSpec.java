package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 姿态与常驻指令的数据（leader_commands §10.1，fakesoldiers/leader_orders.json）：选项 → 效果名，核心代码只按效果分支，不按选项 id。
 * 效果值按名字注册（EFFECTS）；数据引用了没注册的值、缺图标或名字、id 重复都让加载失败并报 JSON 路径，保留旧配置。
 * 面板格不在数据里：交战姿态与移动命令各在自己的属性页上按列表顺序排（stance_v3 §7）。攻击是代码注册的临时指令，不在这里
 */
public final class LeaderOrderSpec {
    public static final String RESOURCE = "/fakesoldiers/leader_orders.json";

    public record Option(String id, String label, String icon, String note, List<String> params, Map<String, String> effects) {
        String effect(String type) {
            return effects.get(type);
        }

        /** 带一个点：pos = 必填（驻扎、自由活动，作者 10-31 Q12 起没有原地版），pos? = 可选（留给以后的指令） */
        public boolean takesPos() {
            return params.contains("pos?") || params.contains("pos");
        }

        public boolean needsPos() {
            return params.contains("pos");
        }

        public boolean takesRoute() {
            return params.contains("route");
        }
    }

    /** 已注册的效果类型与值（§10.1 表）；姿态要 target，常驻指令要 anchor / station / scan */
    static final Map<String, Set<String>> EFFECTS = Map.of(
            "target", Set.of("enemy", "passive", "ceasefire"),
            "anchor", Set.of("leader", "slotOrSelf", "pointOrSelf", "route"),
            "station", Set.of("formation", "wander", "stand"),
            "scan", Set.of("dynamic", "fixed"));
    private static final List<String> STANCE_NEEDS = List.of("target"), ORDER_NEEDS = List.of("anchor", "station", "scan");
    static final Set<String> PARAMS = Set.of("pos", "pos?", "route");

    static LeaderOrderSpec current;

    public final List<Option> stances, orders;

    private LeaderOrderSpec(List<Option> stances, List<Option> orders) {
        this.stances = stances;
        this.orders = orders;
    }

    public static LeaderOrderSpec get() {
        if (current == null) current = parse(read(LeaderOrderSpec.class.getResourceAsStream(RESOURCE)));
        return current;
    }

    public static JsonObject read(InputStream in) {
        try (in; var r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(r).getAsJsonObject();
        } catch (IOException | NullPointerException e) {
            throw new IllegalArgumentException("leader_orders.json 读不出来：" + e);
        }
    }

    static LeaderOrderSpec parse(JsonObject root) {
        Set<String> ids = new HashSet<>();
        List<Option> st = list(root, "stances", STANCE_NEEDS, ids), od = list(root, "orders", ORDER_NEEDS, ids);
        if (st.isEmpty() || od.isEmpty()) throw new IllegalArgumentException("$.stances 与 $.orders 都不能为空");
        // 出兵默认 = 第一个锚点为领袖的指令（跟随我）；列表顺序按允许的移动由少到多排（作者 11-07：坚守原地 · 驻扎 · 跟随 · 巡逻 · 自由活动）
        if (od.stream().noneMatch(o -> o.effect("anchor").equals("leader"))) throw new IllegalArgumentException("$.orders 要有一项出兵默认（anchor = leader）");
        return new LeaderOrderSpec(List.copyOf(st), List.copyOf(od));
    }

    private static List<Option> list(JsonObject root, String key, List<String> needs, Set<String> ids) {
        JsonArray arr = root.getAsJsonArray(key);
        if (arr == null) throw new IllegalArgumentException("$." + key + " 缺失");
        List<Option> out = new ArrayList<>();
        for (int i = 0; i < arr.size(); i++) {
            String at = "$." + key + "[" + i + "]";
            JsonObject o = arr.get(i).getAsJsonObject();
            String id = JsonReq.nonBlankText(o, "id", at);
            if (!ids.add(id)) throw new IllegalArgumentException(at + ".id 重复 " + id);
            Map<String, String> eff = new LinkedHashMap<>();
            JsonObject e = o.getAsJsonObject("effects");
            if (e == null) throw new IllegalArgumentException(at + ".effects 缺失");
            for (Map.Entry<String, JsonElement> en : e.entrySet()) {
                Set<String> ok = EFFECTS.get(en.getKey());
                if (ok == null || !needs.contains(en.getKey())) throw new IllegalArgumentException(at + ".effects." + en.getKey() + " 未注册的效果类型");
                if (!ok.contains(en.getValue().getAsString()))
                    throw new IllegalArgumentException(at + ".effects." + en.getKey() + " 效果值没有实现：" + en.getValue().getAsString());
                eff.put(en.getKey(), en.getValue().getAsString());
            }
            for (String need : needs) if (!eff.containsKey(need)) throw new IllegalArgumentException(at + ".effects." + need + " 缺失");
            List<String> params = new ArrayList<>();
            if (o.has("params")) for (JsonElement p : o.getAsJsonArray("params")) {
                if (!PARAMS.contains(p.getAsString())) throw new IllegalArgumentException(at + ".params 未注册的参数类型 " + p.getAsString());
                params.add(p.getAsString());
            }
            out.add(new Option(id, JsonReq.nonBlankText(o, "label", at), JsonReq.nonBlankText(o, "icon", at), JsonReq.nullableText(o, "note"), List.copyOf(params), eff));
        }
        return out;
    }

    public Option stance(String id) {
        for (Option o : stances) if (o.id.equals(id)) return o;
        return null;
    }

    public Option order(String id) {
        for (Option o : orders) if (o.id.equals(id)) return o;
        return null;
    }

    /** 出兵默认：第一个姿态、第一个锚点为领袖的常驻指令 */
    public String defStance() {
        return stances.get(0).id();
    }

    public String defOrder() {
        for (Option o : orders) if ("leader".equals(o.effect("anchor"))) return o.id();
        return orders.get(0).id();
    }

    public String label(String id) {
        Option o = stance(id);
        if (o == null) o = order(id);
        return o == null ? id : o.label();
    }

    // ---------------- 效果名 → OrderView 的枚举（核心只认这里） ----------------

    public static OrderView.Gate gate(Option stance) {
        return switch (stance.effect("target")) {
            case "passive" -> OrderView.Gate.PASSIVE;
            case "ceasefire" -> OrderView.Gate.CEASEFIRE;
            default -> OrderView.Gate.ENEMY;
        };
    }

    public static OrderView.Station station(Option order) {
        return switch (order.effect("station")) {
            case "wander" -> OrderView.Station.WANDER;
            case "stand" -> OrderView.Station.STAND;
            default -> OrderView.Station.FORMATION;
        };
    }

    public static OrderView.Scan scan(Option order) {
        return "fixed".equals(order.effect("scan")) ? OrderView.Scan.FIXED : OrderView.Scan.DYNAMIC;
    }

    /** 锚点种类：dest = 指令带了目的地 / 路线，here = 目的地 / 路线与兵同维度 */
    public static OrderView.Anchor anchor(Option order, boolean dest, boolean here) {
        return switch (order.effect("anchor")) {
            case "slotOrSelf" -> !dest || here ? OrderView.Anchor.SELF : OrderView.Anchor.LOCAL;
            case "pointOrSelf" -> !dest ? OrderView.Anchor.SELF : here ? OrderView.Anchor.POINT : OrderView.Anchor.LOCAL;
            case "route" -> here ? OrderView.Anchor.ROUTE : OrderView.Anchor.LOCAL;
            default -> OrderView.Anchor.LEADER;
        };
    }

    /** 驻扎类（有拴绳、目的地按每兵阵位采点）：anchor = slotOrSelf */
    public static boolean slots(Option order) {
        return "slotOrSelf".equals(order.effect("anchor"));
    }
}
