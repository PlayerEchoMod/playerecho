package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.data.JsonReq;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 进入世界提示在世界存档里的记录（纯 JSON，单元测试直接测；docs/design/join_notice_1117.md）。根上的 joinNotice：
 * kits = 上次开服时各内置 kit 的版本；bumps = 内置 kit id → 它的版本在哪个 mod 版本里升的（最近一次）；
 * seen = 玩家 UUID → {mod = 看过的 mod 版本, kits = 那时各内置 kit 的版本}。
 */
public final class JoinNoticeStore {
    public static final String KEY = "joinNotice", KITS = "kits", BUMPS = "bumps", SEEN = "seen", MOD = "mod";

    private JoinNoticeStore() {}

    private static JsonObject section(JsonObject root) {
        if (!(root.get(KEY) instanceof JsonObject)) root.add(KEY, new JsonObject());
        return root.getAsJsonObject(KEY);
    }

    private static JsonObject child(JsonObject o, String key) {
        if (!(o.get(key) instanceof JsonObject)) o.add(key, new JsonObject());
        return o.getAsJsonObject(key);
    }

    /**
     * 读档后（内置 kit 升级之后）调：版本比上次开服时高的内置 kit，连同这次升级换新 / 保留的（moved；第一次开这一版、还没有快照时只有它们可知），
     * 记成在 mod 这个版本里升的；再把 current 记成快照。返回存档改没改
     */
    public static boolean kitsLoaded(JsonObject root, Map<String, Integer> current, Collection<String> moved, String mod) {
        JsonObject s = section(root);
        boolean had = s.get(KITS) instanceof JsonObject;
        JsonObject prev = child(s, KITS), bumps = child(s, BUMPS);
        boolean changed = !had;
        for (var e : current.entrySet()) {
            int before = JsonReq.integerOr(prev, e.getKey(), -1);
            if ((before >= 0 && e.getValue() > before || moved.contains(e.getKey())) && !mod.equals(JsonReq.primitiveText(bumps, e.getKey()))) {
                bumps.addProperty(e.getKey(), mod);
                changed = true;
            }
            if (before != e.getValue()) {
                prev.addProperty(e.getKey(), e.getValue());
                changed = true;
            }
        }
        return changed;
    }

    /** 这名玩家这一版该不该看：没有记录，或记的 mod 版本和现在不同（改旧、改新都算） */
    public static boolean due(JsonObject root, String uuid, String mod) {
        JsonObject seen = root.get(KEY) instanceof JsonObject s && s.get(SEEN) instanceof JsonObject o ? o : null;
        return seen == null || !(seen.get(uuid) instanceof JsonObject p) || !mod.equals(JsonReq.primitiveText(p, MOD));
    }

    /** 在这个 mod 版本里升过的内置 kit（/pecho welcome 与没有记录的玩家用） */
    public static List<String> bumpedIn(JsonObject root, Map<String, Integer> current, String mod) {
        List<String> out = new ArrayList<>();
        if (!(root.get(KEY) instanceof JsonObject s) || !(s.get(BUMPS) instanceof JsonObject bumps)) return out;
        for (String id : current.keySet()) if (mod.equals(JsonReq.primitiveText(bumps, id))) out.add(id);
        return out;
    }

    /** 记下他看过这一版：mod 版本与此刻各内置 kit 的版本 */
    public static void markSeen(JsonObject root, String uuid, String mod, Map<String, Integer> current) {
        JsonObject p = new JsonObject(), kits = new JsonObject();
        p.addProperty(MOD, mod);
        for (var e : current.entrySet()) kits.addProperty(e.getKey(), e.getValue());
        p.add(KITS, kits);
        child(section(root), SEEN).add(uuid, p);
    }

    /** fresh = 已换成新版的；kept = 存档里还有这套的覆盖（改过的，保留了他们的版本） */
    public record Split(List<String> fresh, List<String> kept) {}

    public static Split split(List<String> ids, Predicate<String> overridden) {
        List<String> fresh = new ArrayList<>(), kept = new ArrayList<>();
        for (String id : ids) (overridden.test(id) ? kept : fresh).add(id);
        return new Split(fresh, kept);
    }
}
