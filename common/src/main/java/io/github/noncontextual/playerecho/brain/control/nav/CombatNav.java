package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 作战寻路的三条省开销规则（docs/design/combat_nav.md §2，11-12）。纯函数，只按格与 tick 算；开关各自一个，A/B 用。
 * <ul>
 * <li>C1 swimColumn（{@link PathFollow}）：水路步骤那一列兵浮在上面就算在路上 / 到了这一步</li>
 * <li>C2 airGoal（Navigator 追敌）：目标在空中（看到的位置正下方 4 格内没有可站格）时目的地投到它正下方的地面；目标在空中挪动不重找，
 *     除非投影点挪出 max(AIR_SLACK, AIR_FRAC × 兵到旧目的地的水平距离)</li>
 * <li>C1b swimProgress（PathFollow）、C2b airLevel、C4 chaseRejoin、C5 lazyEdit：见各常量与 combat_nav.md §6</li>
 * <li>C3 airStart（Navigator）：兵自己在半空（不着地、不在水里、没在骑乘 / 爬梯；滑翔也算）且起点格不可站时不起搜索，落地再找</li>
 * </ul>
 */
public final class CombatNav {
    private CombatNav() {}

    /** C4：追敌的完整路刚到手就被挤离路头（或路头已过时）时接回原路，不整条重搜 */
    public static boolean CHASE_REJOIN = true;
    /** C5：追敌时「旧路走完一半再换」也管带改地形的路 */
    public static boolean LAZY_EDIT = true;

    /** C1：兵脚那格比水路步骤高出至多这么多格时才按「浮在这一列上」算（再深的水看作不是同一条路） */
    public static final int SWIM_COLUMN_MAX = 8;
    /** C2：从目标格往下最多找这么多格的地面（普通投影是 4 格；再深按没有地面，照旧） */
    public static final int AIR_DEPTH = 64;
    /** C2：投影点水平挪动不超过 max(AIR_SLACK, AIR_FRAC × 兵到旧目的地的水平距离) 时不算挪了（AI 助手代定，11-12） */
    public static final double AIR_SLACK = 8, AIR_FRAC = 0.5;

    /**
     * C1：(sx, sy, sz) 是一个水路步骤、兵脚高 py 那格在它上方 0..SWIM_COLUMN_MAX 格、中间各格都是水、兵脚那格能容身：兵浮在这一列上。
     * 原版 bot 不会潜（SwimRule 整个人在水下时替兵按跳上浮），A* 却把每个水格都当可站、路可以走在水底
     */
    public static boolean onSwimColumn(BlockGrid g, int sx, int sy, int sz, double py) {
        int top = PathSearch.floor(py);
        if (top < sy || top - sy > SWIM_COLUMN_MAX) return false;
        for (int y = sy; y < top; y++) if (!Cell.has(g.cell(sx, y, sz), Cell.WATER)) return false;
        return Cell.feet(g.cell(sx, top, sz));
    }

    /**
     * C2：从 (x, y, z) 往下第一个可站格的 y，只看 y − 5 到 y − AIR_DEPTH（4 格内由普通投影管）；没有为 Integer.MIN_VALUE。
     * 遇到不可穿过的格（实心）就停：目标在屋顶 / 岩层上方的空中时投到那一层上面
     */
    static int groundBelow(BlockGrid g, int x, int y, int z) {
        for (int k = 5; k <= AIR_DEPTH; k++) {
            int c = g.cell(x, y - k, z);
            if (Cell.has(c, Cell.UNLOADED)) return Integer.MIN_VALUE;
            if (Moves.standable(g, x, y - k, z)) return y - k;
            if (!Cell.feet(c)) return Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    /**
     * C2 迟滞：上一个目的地 (wx, wz)、这一次的投影点 (nx, nz)、兵所在格 (sx, sz)。投影点水平挪动不超过 max(AIR_SLACK, AIR_FRAC × 兵到旧目的地)
     * 时返回 true（不算挪了：不重找、不换在跑的搜索）
     */
    public static boolean airHold(int wx, int wz, int nx, int nz, int sx, int sz) {
        double shift = Math.hypot(nx - wx, nz - wz), dist = Math.hypot(wx - sx, wz - sz);
        return shift <= Math.max(AIR_SLACK, AIR_FRAC * dist);
    }

    /** C2b：没找到 */
    static final long NONE = Long.MIN_VALUE;

    /** C2b / C2 迟滞共用的容差：max(AIR_SLACK, AIR_FRAC × 兵到目标的水平距离) */
    public static double airTolerance(int tx, int tz, int sx, int sz) {
        return Math.max(AIR_SLACK, AIR_FRAC * Math.hypot(tx - sx, tz - sz));
    }

    /**
     * C2b：从目标的 x / z 沿直线朝兵走（每次 1 格，最多容差那么远、不越过兵），每处按 dy = 0, −1, +1, −2, +2 看兵那一层 (sy + dy) 有没有可站格，
     * 第一个就是（离目标 x / z 最近的同层可站格）；没有为 NONE。最多 5 × (容差 + 1) 次查格
     */
    static long levelNear(BlockGrid g, int tx, int tz, int sx, int sy, int sz) {
        double dist = Math.hypot(tx - sx, tz - sz), lim = Math.min(airTolerance(tx, tz, sx, sz), dist);
        for (int k = 0; k <= lim; k++) {
            double f = dist == 0 ? 0 : k / dist;
            int x = PathSearch.floor(tx + 0.5 + (sx - tx) * f), z = PathSearch.floor(tz + 0.5 + (sz - tz) * f);
            for (int dy : LEVEL_DY) if (Moves.standable(g, x, sy + dy, z)) return Moves.pack(x, sy + dy, z);
        }
        return NONE;
    }

    private static final int[] LEVEL_DY = {0, -1, 1, -2, 2};

    /** C2 / C2b 投影目的地的半径 */
    static final double AIR_R = 2;

    /**
     * W5 P0-2：投影点 (gx, gy, gz) 兵在起点格 (sx, sy, sz) 就已经到了、目标那一层 ty 却不在兵这一层：照它搜只得到 steps=1 的空路、兵原地不动，
     * 这次投影作废
     */
    static boolean idleProjection(int gx, int gy, int gz, int ty, int sx, int sy, int sz) {
        return new PathSearch.Goal(gx, gy, gz, AIR_R).reached(sx, sy, sz) && !new PathSearch.Goal(gx, ty, gz, AIR_R).level(sy);
    }

    public record AirProjection(PathSearch.Goal goal, boolean unreachable, boolean idle) {
        public static final AirProjection NONE = new AirProjection(null, false, false);
        private static final AirProjection IDLE = new AirProjection(null, false, true);
        private static final AirProjection UNREACHABLE = new AirProjection(null, true, false);
    }

    /** combat_nav.md §2 C2 / C2b */
    public static AirProjection projectAirGoal(BlockGrid g, PathSearch.Goal base, int sx, int sy, int sz, int maxFall) {
        if (Moves.standable(g, base.x(), base.y(), base.z())) return AirProjection.NONE;
        long level = levelNear(g, base.x(), base.z(), sx, sy, sz);
        boolean idle = level != NONE && idleProjection(Moves.unpackX(level), Moves.unpackY(level), Moves.unpackZ(level), base.y(), sx, sy, sz);
        if (level != NONE && !idle)
            return new AirProjection(new PathSearch.Goal(Moves.unpackX(level), Moves.unpackY(level), Moves.unpackZ(level), AIR_R), false, false);
        int gy = groundBelow(g, base.x(), base.y(), base.z());
        if (gy != Integer.MIN_VALUE) {
            if (idleProjection(base.x(), gy, base.z(), base.y(), sx, sy, sz)) return AirProjection.IDLE;
            if (gy >= sy - maxFall) return new AirProjection(new PathSearch.Goal(base.x(), gy, base.z(), AIR_R), false, idle);
        }
        return idle ? AirProjection.IDLE : AirProjection.UNREACHABLE;
    }

    /** C4：追敌完整路采纳后多少 tick 内、丢时走到前几步以内才接回；从丢处往前看几步；接的那一格离兵水平多远以内 */
    public static final int REJOIN_TTL = 60, REJOIN_FIRST = 4, REJOIN_SPAN = 8;
    public static final double REJOIN_R = 8;

    /**
     * 「旧路走完一半再换」（R2，Navigator lazy）：追敌或跟首领足迹、手上的路还没走到一半时，目标挪了不按固定间隔重找。原先只管不带改地形的路；
     * C5 起追敌时带改地形（搭 / 挖）的路也管（terrain 追查：1756 条追敌改地形路里 1097 条被 moved:target 换掉）
     */
    public static boolean lazyKeep(boolean chase, boolean trail, boolean edits, int index, int size) {
        return (chase || trail) && (!edits || LAZY_EDIT && chase) && index * 2 < size;
    }

    /**
     * C3：兵在半空、起点格不可站（被打飞 / 跳崖 / 风弹升空 / 滑翔），这一 tick 不起搜索。滑翔原先排除在外（以为飞行中借走廊要它），
     * 但 SharedRouting.inFlight 只在兵着地时借；a1-terrain 剩下的 313 次只展开起点的 EXHAUSTED 里 255 次是滑翔的兵起的（combat_nav.md §6）
     */
    public static boolean airStart(boolean onGround, boolean inWater, boolean vehicle, boolean climbing, boolean startStandable) {
        return !onGround && !inWater && !vehicle && !climbing && !startStandable;
    }
}
