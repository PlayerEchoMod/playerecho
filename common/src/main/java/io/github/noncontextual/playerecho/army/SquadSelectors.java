package io.github.noncontextual.playerecho.army;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 命令里的小队选择器 */
public final class SquadSelectors {
    private SquadSelectors() {}

    public static final SquadScope ALL_SQUADS = SquadScope.ALL;
    public static java.util.Set<Integer> squadSet(String faction, SquadScope scope) {
        var out = new java.util.LinkedHashSet<Integer>();
        for (int n = 1; n <= Squad.NUMBERED; n++) if (scope.contains(n)) out.add(n);
        for (int n : Squad.poolNos(faction)) if (scope.contains(n)) out.add(n);
        return out;
    }

    public static SquadScope parseSquads(String faction, String t) {
        if (t.equals("all")) return ALL_SQUADS;
        if (t.equals("none")) return SquadScope.NONE;
        var out = new java.util.LinkedHashSet<Integer>();
        for (String part : t.split(",", -1)) {
            int[] nos = LeaderDispatcher.parseSquad(faction, part.trim());
            if (nos.length == 0 || nos[0] < 0) return null;
            for (int n : nos) out.add(n);
        }
        return SquadScope.of(out);
    }

    public static String squadsLabel(String faction, SquadScope scope) {
        if (allSquadsSelected(faction, scope)) return "全部编队";
        List<String> out = new ArrayList<>();
        int[] pools = Squad.poolNos(faction);
        if (java.util.Arrays.stream(pools).allMatch(scope::contains)) out.add("未编队");
        else for (int n : pools) if (scope.contains(n)) out.add(Squad.poolName(faction, n));
        for (int n = 1; n <= Squad.NUMBERED; n++) if (scope.contains(n)) out.add("第" + n + "队");
        return out.isEmpty() ? "未选编队" : String.join("、", out);
    }

    /** 池的写法按这个阵营的池表；它没有的池号不写 */
    public static String selector(String faction, SquadScope scope) {
        if (allSquadsSelected(faction, scope)) return "all";
        return String.join(",", Squad.ordered(scope.squads()).stream()
                .filter(n -> Squad.exists(faction, n)).map(n -> Squad.token(faction, n)).toList());
    }

    public static boolean allSquadsSelected(SquadScope scope) {
        return allSquadsSelected(LeaderArmy.ROOT_KEYED, scope);
    }

    public static boolean allSquadsSelected(String faction, SquadScope scope) {
        return scope.all() || squadSet(faction, scope).size() == Squad.NUMBERED + Squad.poolNos(faction).length;
    }

    public static String squadsToken(SquadScope scope) {
        return squadsToken(LeaderArmy.ROOT_KEYED, scope, true);
    }

    public static String squadsToken(String faction, SquadScope scope) {
        return squadsToken(faction, scope, false);
    }

    static String squadsToken(String faction, SquadScope scope, boolean foreign) {
        if (scope.all()) return "all";
        List<String> tokens = new ArrayList<>();
        for (Squad.Pool pool : Squad.pools(faction)) if (scope.contains(pool.no())) tokens.add(pool.aliases().getFirst());
        // An entry point without an army can still format an army-specific pool by stable ID.
        if (foreign) for (int n = Squad.POOL_BASE; n < Squad.COUNT; n++)
            if (n != Squad.AUXILIARIES && scope.contains(n) && Squad.poolInfo(faction, n) == null) tokens.add(String.valueOf(n));
        for (int n = 1; n <= Squad.NUMBERED; n++) if (scope.contains(n)) tokens.add(String.valueOf(n));
        return tokens.isEmpty() ? "none" : String.join(",", tokens);
    }
}
