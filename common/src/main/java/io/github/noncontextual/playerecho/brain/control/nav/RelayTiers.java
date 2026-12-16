package io.github.noncontextual.playerecho.brain.control.nav;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 接力跟随的分层与选中继人（docs/design/relay_follow.md §2b）：同一首领未到站位的兵按直线距离分四层（各 25%，向上取整），
 * L2 借 L1、L3 借 L2、L4 借 L3。纯逻辑、无 Minecraft 依赖。层号 1–4，0 = 不分层。
 */
public final class RelayTiers {
    public static final boolean ENABLED = false;
    /** relay_follow.md §3：到自己站位直线距离不超过这么多格不接力 */
    public static final double RELAY_FAR = 32;
    /** relay_follow.md §3：到中继点这么多格内算到（转接中继人的剩余路径） */
    public static final double RELAY_REACH = 6;
    /** relay_follow.md §3：重排间隔（tick） */
    public static final int RELAY_RANK = 40;
    /** relay_follow.md §3：换层迟滞（格） */
    public static final double RELAY_HYST = 4;
    /** relay_follow.md §3：启用的最少未到站人数 */
    public static final int RELAY_MIN = 8;
    static final int TIERS = 4;

    /** 一名未到站的兵：id、到自己站位的直线距离、上次层号（0 = 没有） */
    public record Unit(UUID id, double dist, int tier) {}

    /** 选中继人的候选：层号、到本兵的直线距离、此刻是否合格（有路在走、看得见等，由宿主判） */
    public record Candidate(UUID id, int tier, double dist, boolean ok) {}

    private RelayTiers() {}

    /** §2b 第 4 条：同一首领未到站 ≥ RELAY_MIN 且本兵直线距离 > RELAY_FAR */
    public static boolean enabled(int count, double dist) {
        return count >= RELAY_MIN && dist > RELAY_FAR;
    }

    /** 新层号（id → 1..4）；人数不足 RELAY_MIN 时全部为 0。只有越过旧层边界 ≥ RELAY_HYST 格才换层 */
    public static Map<UUID, Integer> tiers(List<Unit> units) {
        Map<UUID, Integer> out = new HashMap<>();
        int n = units.size();
        if (n < RELAY_MIN) {
            for (Unit u : units) out.put(u.id(), 0);
            return out;
        }
        List<Unit> sorted = new ArrayList<>(units);
        sorted.sort(Comparator.comparingDouble(Unit::dist).thenComparing(Unit::id));
        int size = (n + TIERS - 1) / TIERS, tiers = (n + size - 1) / size;
        // edge[k] = 第 k 层与第 k+1 层之间的边界距离（两侧相邻两人的中点）
        double[] edge = new double[tiers];
        for (int k = 1; k < tiers; k++) edge[k] = (sorted.get(k * size - 1).dist() + sorted.get(k * size).dist()) / 2;
        for (int i = 0; i < n; i++) {
            Unit u = sorted.get(i);
            int fresh = i / size + 1, old = u.tier(), t = fresh;
            if (old >= 1 && old <= tiers && fresh != old
                    && (fresh > old ? u.dist() < edge[old] + RELAY_HYST : u.dist() > edge[old - 1] - RELAY_HYST)) t = old;
            out.put(u.id(), t);
        }
        return out;
    }

    /** §2b 第 3 条：前一层里离本兵最近的合格者；没有就再往前一层，都没有返回 null */
    public static UUID pickRelay(int tier, List<Candidate> candidates) {
        for (int t = tier - 1; t >= 1; t--) {
            Candidate best = null;
            for (Candidate c : candidates) if (c.ok() && c.tier() == t && (best == null || c.dist() < best.dist())) best = c;
            if (best != null) return best.id();
        }
        return null;
    }
}
