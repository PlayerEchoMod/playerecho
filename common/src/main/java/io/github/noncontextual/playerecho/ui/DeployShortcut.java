package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.server.level.ServerPlayer;

/**
 * Confirmed deployment scopes are world identities, never portable preferences. One row per transport: GATE = the gate's saved scope;
 * PEARL / STEALTH = the last rod binding / horn assignment, read by the deploy cell's left click (DEP1206 B3).
 */
public final class DeployShortcut {
    public static final String KEY = "deploymentShortcuts";
    static final String MODE = StrikeSettings.Transport.GATE.name();
    private static final StrikeSettings.Transport GATE = StrikeSettings.Transport.GATE;
    public record Scope(Map<Integer, String> squads) {
        public Scope { squads = Map.copyOf(squads); }
        public SquadScope selection() { return SquadScope.of(squads.keySet()); }
    }
    private DeployShortcut() {}

    /** 别的军队的出兵范围在这名玩家那一格的下一层 armies.<军队 id>（design/army_model.md §4.5）；NULL 军的在那一格本身，存档格式不改 */
    private static JsonObject mine(JsonObject all, ServerPlayer player, LeaderArmy army, boolean create) {
        JsonObject o = all.get(player.getStringUUID()) instanceof JsonObject x ? x : null;
        if (o == null) { if (!create) return null; all.add(player.getStringUUID(), o = new JsonObject()); }
        if (army == LeaderArmy.nul()) return o;
        JsonObject armies = o.get(StrikeStore.ARMIES) instanceof JsonObject x ? x : null;
        if (armies == null) { if (!create) return null; o.add(StrikeStore.ARMIES, armies = new JsonObject()); }
        JsonObject own = armies.get(army.faction) instanceof JsonObject x ? x : null;
        if (own == null && create) armies.add(army.faction, own = new JsonObject());
        return own;
    }

    public static Scope read(ServerPlayer player, LeaderArmy army) {
        return read(player, army, GATE);
    }

    public static Scope read(ServerPlayer player, LeaderArmy army, StrikeSettings.Transport transport) {
        String mode = transport.name();
        var root = WorldState.root();
        if (!(root.get(KEY) instanceof JsonObject all)) return null;
        JsonObject mine = mine(all, player, army, false);
        if (mine == null || !mine.has(mode)) return null;
        String path = KEY + "." + player.getStringUUID() + (army == LeaderArmy.nul() ? "" : "." + StrikeStore.ARMIES + "." + army.faction) + "." + mode;
        if (mine.get(mode) instanceof JsonObject saved) return parse(saved, path);
        ModLog.dataFailure(path, new IllegalArgumentException("Expected deployment shortcut object"));
        return null;
    }

    static Scope parse(JsonObject saved, String path) {
        Map<Integer, String> squads = new LinkedHashMap<>();
        try {
            if (!(saved.get("squads") instanceof JsonObject rows) || rows.size() == 0)
                throw new IllegalArgumentException("Expected deployment shortcut squads");
            for (var row : rows.entrySet()) {
                int n = Integer.parseInt(row.getKey());
                if (n < 0 || n >= Squad.COUNT || !row.getValue().isJsonPrimitive() || !row.getValue().getAsJsonPrimitive().isString())
                    throw new IllegalArgumentException("Invalid deployment shortcut squad");
                String id = row.getValue().getAsString();
                if (id.isBlank()) throw new IllegalArgumentException("Missing deployment shortcut squad id");
                squads.put(n, id);
            }
            return new Scope(squads);
        } catch (RuntimeException malformed) {
            ModLog.dataFailure(path, malformed);
            return null;
        }
    }

    public static JsonObject json(Scope scope) {
        var saved = new JsonObject(); var rows = new JsonObject();
        scope.squads().forEach((n, id) -> rows.addProperty(String.valueOf(n), id));
        saved.add("squads", rows);
        return saved;
    }

    public static String problem(ServerPlayer player, LeaderArmy army) {
        Scope scope = read(player, army);
        if (scope == null) return "未配置出兵范围，右键选择编队";
        if (!validScope(army, scope)) return "编队已变化，右键重新确认范围";
        return null;
    }

    public static boolean validScope(LeaderArmy army, Scope scope) {
        return scope != null && !scope.squads().isEmpty() && scope.squads().entrySet().stream()
                .allMatch(row -> Squad.exists(army.faction, row.getKey()) && row.getValue().equals(army.squads[row.getKey()].identity));
    }

    public static Scope capture(LeaderArmy army, Set<Integer> nos) {
        var ids = new LinkedHashMap<Integer, String>();
        for (int n : nos) if (Squad.exists(army.faction, n)) ids.put(n, army.squads[n].identity);
        return new Scope(ids);
    }

    public static boolean save(ServerPlayer player, LeaderArmy army, Scope scope) {
        return save(player, army, GATE, scope);
    }

    public static boolean save(ServerPlayer player, LeaderArmy army, StrikeSettings.Transport transport, Scope scope) {
        if (!Tokens.carries(player, army.faction) || !validScope(army, scope)) return false;
        return WorldState.edit(KEY, root -> {
            var all = root.get(KEY) instanceof JsonObject o ? o : new JsonObject();
            root.add(KEY, all);
            mine(all, player, army, true).add(transport.name(), json(scope));
        });
    }

    public static String label(ServerPlayer player, LeaderArmy army) {
        return label(army.faction, read(player, army));
    }

    /** 池的名字和写法按这个阵营的池表。 */
    public static String label(String faction, Scope scope) {
        if (scope == null) return "未配置";
        var ordered = new TreeSet<>(scope.squads().keySet());
        if (ordered.contains(Squad.AUXILIARIES)) return "原外援编队（请重新选择）";
        var parts = new java.util.ArrayList<String>();
        var pools = ordered.stream().filter(n -> Squad.isPool(n) && Squad.poolInfo(faction, n) != null).toList();
        if (pools.size() == Squad.poolNos(faction).length) parts.add("未编队");
        else if (pools.size() == 1) parts.add(Squad.poolName(faction, pools.getFirst()));
        else if (!pools.isEmpty()) parts.add("未编队 " + String.join("/", pools.stream().map(n -> Squad.token(faction, n)).toList()));
        for (int n = 1; n <= Squad.NUMBERED; n++) if (ordered.contains(n)) {
            int end = n; while (end < Squad.NUMBERED && ordered.contains(end + 1)) end++;
            parts.add(n == end ? String.valueOf(n) : n + "–" + end); n = end;
        }
        return String.join("、", parts);
    }

    /** 出兵页「出兵范围」：存的是面板对着的那支军队的范围 */
    static void choose(ServerPlayer player) {
        LeaderArmy army = StrikePanel.army(player);
        Scope opened = capture(army, java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()));
        SquadPanel.openPick(player, new SquadPanel.Pending("deploy-config-" + MODE, "", "保存出兵范围", picked -> {
            Set<Integer> nos = new TreeSet<>(picked.squads());
            if (picked.all()) {
                var roster = SquadOps.roster(army);
                for (int n = 0; n < Squad.COUNT; n++) if (Squad.exists(army.faction, n) && !SquadOps.empty(army, roster, n)) nos.add(n);
            }
            var selected = new LinkedHashMap<Integer, String>();
            for (int n : nos) selected.put(n, opened.squads().get(n));
            if (!save(player, army, new Scope(selected))) {
                LeaderNotify.actionBar(player, "保存失败或编队已变化，出兵范围未改"); return;
            }
            // 「全部」= 身上每支军队各自的全部编队（panel_tidy_1115「出兵……对身上所有信物的兵一起生效」）
            for (String f : BlockPreferencePage.alsoAll(player, picked.scope())) {
                LeaderArmy other = LeaderArmy.of(f);
                var roster = SquadOps.roster(other);
                Set<Integer> all = new TreeSet<>();
                for (int n = 0; n < Squad.COUNT; n++) if (Squad.exists(f, n) && !SquadOps.empty(other, roster, n)) all.add(n);
                if (!all.isEmpty()) save(player, other, capture(other, all));
            }
            LeaderNotify.actionBar(player, "已保存出兵范围；尚未出兵");
            StrikePanel.openView(player, StrikePanel.View.DEPLOYMENT);
        }, () -> StrikePanel.openView(player, StrikePanel.View.DEPLOYMENT), "保存出兵范围"));
    }
}
