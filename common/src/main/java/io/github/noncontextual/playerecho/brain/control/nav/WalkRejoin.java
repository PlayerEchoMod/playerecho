package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * R1 walkRejoin（docs/design/nav_batch3.md §1）：没有战斗目标的走路路（归队 / 跟随 / 站位 / 移动到）。纯函数，Navigator 调用。
 * <ul>
 * <li>a 接回：被挤开（偏离）丢掉的走路路，目标没挪出 SAME_GOAL 格、路没坏、TTL 内：从脚下小搜索接回原路前面最近的一格（同 C4，PathReuse.nearestAhead）</li>
 * <li>b 限流：同一处（目标 SAME_GOAL 格内、起点 THROTTLE_START 格内）的搜索以半截路收场后 THROTTLE tick 内不起新的整条搜索</li>
 * <li>c 有用的半截路走到头再换：终点比起点离目的地近 KEEP_GAIN 格以上的半截路，目的地挪动不按固定间隔重找</li>
 * </ul>
 * b、c 只管不往高处去的目的地（高出 maxFall 以内；往上搭的有 N4 / N5 管）
 */
public final class WalkRejoin {
    private WalkRejoin() {}

    public static boolean ON = true;
    /** a：采纳后多久内被挤开还接回（AI 助手代定：撞 4000 节点上限的半截路约 100–150 步，疾跑走完约 400–550 tick）；从丢处往前看几步、接的那一格离兵多远以内 */
    public static final int TTL = 600, SPAN = 8;
    public static final double REJOIN_R = 8;
    /** 「同一处」：目标挪动不超过这么多格（3D） */
    public static final double SAME_GOAL = 4;
    /** b：限流多久、起点离上次起点多远以内 */
    public static final int THROTTLE = 20;
    public static final double THROTTLE_START = 8;
    /** c：半截路的终点比起点离目的地近至少这么多格才算有用 */
    public static final double KEEP_GAIN = 8;

    public static boolean sameGoal(PathSearch.Goal a, PathSearch.Goal b) {
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz <= SAME_GOAL * SAME_GOAL;
    }

    /** 不往高处去（目的地比起点高出 maxFall 以内） */
    public static boolean level(PathSearch.Goal want, int sy, int maxFall) {
        return want.y() - sy <= maxFall;
    }

    /**
     * a：不接回的原因（null = 可以接）。adoptedAt = 采纳 tick，brokenAt = 最近一次路坏的 tick（PlanState.brokenAt），was = 采纳时的目标
     */
    public static String refuse(int now, int adoptedAt, int brokenAt, PathSearch.Goal was, PathSearch.Goal want) {
        if (now - adoptedAt > TTL) return "ttl";
        if (brokenAt >= adoptedAt) return "broken";
        if (!sameGoal(was, want)) return "goal";
        return null;
    }

    /** b：上一次以半截路收场的搜索（目标 capGoal、起点 cx / cy / cz、tick capAt）之后，这一次在同一处、THROTTLE 内：不起整条搜索 */
    public static boolean throttled(PathSearch.Goal capGoal, int cx, int cy, int cz, int capAt, PathSearch.Goal want, int sx, int sy, int sz, int now) {
        if (capGoal == null || now - capAt >= THROTTLE || !sameGoal(capGoal, want)) return false;
        double dx = sx - cx, dy = sy - cy, dz = sz - cz;
        return dx * dx + dy * dy + dz * dz <= THROTTLE_START * THROTTLE_START;
    }

    /** c：半截路 path 的终点比起点离 want 近 KEEP_GAIN 格以上 */
    public static boolean useful(Path path, PathSearch.Goal want) {
        if (path.complete() || path.size() < 2) return false;
        return dist(path.get(0), want) - dist(path.last(), want) >= KEEP_GAIN;
    }

    private static double dist(Path.Step s, PathSearch.Goal g) {
        double dx = s.x() - g.x(), dy = s.y() - g.y(), dz = s.z() - g.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
