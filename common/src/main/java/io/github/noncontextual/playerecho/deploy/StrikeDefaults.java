package io.github.noncontextual.playerecho.deploy;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 出兵、开门、凋零轨道炮、TNT 矿车的设置按军队恢复默认。目标、选好的编制和编队归属不是设置，保留 */
public final class StrikeDefaults {
    private static final List<String> KEEP = List.of("kind", "targetPlayer", "targetEntity", "targetName", "positions", "botTemplates",
            "fillScope", "fillTargets", "ceremonySquads", "actionSquads");

    private StrikeDefaults() {}

    /** 设置和默认不同的军队 id */
    public static List<String> changed(UUID player) {
        var mine = WorldState.playerData(StrikeStore.KEY, player);
        if (mine == null) return List.of();
        var all = new JsonObject();
        all.add(player.toString(), mine);
        var root = new JsonObject();
        root.add(StrikeStore.KEY, all);
        return changed(root, player);
    }

    static List<String> changed(JsonObject root, UUID player) {
        var out = new ArrayList<String>();
        if (!(root.get(StrikeStore.KEY) instanceof JsonObject all) || !(all.get(player.toString()) instanceof JsonObject mine)) return out;
        if (differs(root, player, ContentRegistry.NULL)) out.add(ContentRegistry.NULL);
        if (mine.get(StrikeStore.ARMIES) instanceof JsonObject armies)
            for (String army : armies.keySet()) if (differs(root, player, army)) out.add(army);
        return out;
    }

    private static boolean differs(JsonObject root, UUID player, String army) {
        JsonObject now = StrikeStore.toJson(StrikeStore.read(root, player, army)), base = StrikeStore.toJson(fresh(army));
        for (String key : KEEP) {
            now.remove(key);
            base.remove(key);
        }
        return !now.equals(base);
    }

    /** 从没存过时这支军队用的设置（与 {@link NullStrike#settings} 同一口径） */
    private static StrikeSettings fresh(String army) {
        var s = new StrikeSettings();
        s.deploy = GateRules.forFaction(army).def();
        if (!offers(army, s.transport)) for (var t : StrikeSettings.Transport.values()) if (offers(army, t)) {
            s.transport = t;
            break;
        }
        return s;
    }

    private static boolean offers(String army, StrikeSettings.Transport t) {
        return Abilities.offered(army, StrikeSettings.transportAbility(t));
    }

    static void clear(JsonObject root, UUID player, String army) {
        JsonObject now = StrikeStore.toJson(StrikeStore.read(root, player, army)), next = StrikeStore.toJson(fresh(army));
        for (String key : KEEP) {
            next.remove(key);
            if (now.has(key)) next.add(key, now.get(key));
        }
        StrikeStore.write(root, player, army, StrikeStore.fromJson(next));
    }

    /** 先把旧设置另存一份再写；失败时什么都不改 */
    public static boolean reset(UUID player, List<String> armies) {
        if (armies.isEmpty()) return true;
        var old = WorldState.playerData(StrikeStore.KEY, player);
        if (!(old instanceof JsonObject saved) || !WorldState.players().keep(player, StrikeStore.KEY + ".json", saved.toString())) return false;
        if (!WorldState.edit(StrikeStore.KEY, root -> armies.forEach(army -> clear(root, player, army)))) return false;
        NullStrike.forget(player);
        return true;
    }
}
