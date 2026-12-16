package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

/** Geometry for climbing to a leader and choosing connected platform cells. */
public final class ClimbGeometry {
    private ClimbGeometry() {}

    /**
     * 兵站在首领那一层、和首领站立格连着（AC-BRIDGE-6 0.8.1，TODO 4s⑤）：兵碰撞箱四角所在列（脚高层，向内收 1e-3）有一格在"首领站立格经同层可站格
     * （脚下实心、脚那格能进）4 邻连通、切比雪夫半径 JOIN_R 内"的连通块里。与 GameTest ac_bridge_4 / ac_bridge_6 的 level + on 同口径
     */
    public static boolean joinedToLeader(BlockGrid g, NavParams params, double x, double y, double z, double lx, double ly, double lz) {
        return joinedToLeader(g, params, x, y, z, lx, ly, lz, JOIN_R);
    }

    /** joinR：连通块取到切比雪夫第几圈（平台按人数放大时跟着放大：Crowd.platformRadius + 2，不小于 JOIN_R） */
    public static boolean joinedToLeader(BlockGrid g, NavParams params, double x, double y, double z, double lx, double ly, double lz, int joinR) {
        int fy = PathSearch.floor(ly + 0.01), cx = PathSearch.floor(lx), cz = PathSearch.floor(lz);
        if (PathSearch.floor(y + 0.01) != fy) return false;
        // BF1127 G3
        var reach = ReachCache.joined(g, params, cx, fy, cz, joinR, 0);
        for (double ox : new double[]{-0.3 + 1e-3, 0.3 - 1e-3}) for (double oz : new double[]{-0.3 + 1e-3, 0.3 - 1e-3})
            if (reach.contains(Moves.pack(PathSearch.floor(x + ox), fy, PathSearch.floor(z + oz)))) return true;
        return false;
    }

    /** BF1127 G3：站位那一列（脚高在首领层 ±1 内可站的格）在首领站格的相连集合里；站位列哪层都站不住 = 不相连 */
    public static boolean spotJoined(BlockGrid g, NavParams params, double x, double ly, double z, double lx, double lz, int ring) {
        return spotSteps(g, params, x, ly, z, lx, lz, ring) >= 0;
    }

    /** LW1207：同上的相连集合里，站位列离首领站格几步；不相连为 -1 */
    public static int spotSteps(BlockGrid g, NavParams params, double x, double ly, double z, double lx, double lz, int ring) {
        int fy = PathSearch.floor(ly + 0.01), cx = PathSearch.floor(lx), cz = PathSearch.floor(lz), sx = PathSearch.floor(x), sz = PathSearch.floor(z);
        var reach = ReachCache.steps(g, params, cx, fy, cz, ring, 1);
        for (int dy : new int[]{0, 1, -1})
            if (Moves.standable(g, sx, fy + dy, sz)) return reach.get(Moves.pack(sx, fy + dy, sz));
        return -1;
    }

    public static final int JOIN_R = 6;

    /** 首领站立格旁边的格，按离首领从里往外排：切比雪夫圈 1–Crowd.PLATFORM_MAX（用到第几圈由 climbPlan 的 rings 定），同圈按曼哈顿距离（先正交后斜角，往外长时总贴着已有的格），再按方位角 */
    private static final int[][] CLIMB_ORDER;

    static {
        java.util.List<int[]> l = new java.util.ArrayList<>();
        int max = io.github.noncontextual.playerecho.brain.core.Crowd.PLATFORM_MAX;
        for (int dx = -max; dx <= max; dx++) for (int dz = -max; dz <= max; dz++) if (dx != 0 || dz != 0) l.add(new int[]{dx, dz});
        l.sort(java.util.Comparator.<int[]>comparingInt(c -> Math.max(Math.abs(c[0]), Math.abs(c[1])))
                .thenComparingInt(c -> Math.abs(c[0]) + Math.abs(c[1])).thenComparingDouble(c -> Math.atan2(c[1], c[0])));
        CLIMB_ORDER = l.toArray(new int[0][]);
    }

    /**
     * 搭上首领旁边的第 k 个计划（AC-BRIDGE-4）：柱子列 = 与首领列曼哈顿距离为奇数的第 k 个可用格（CLIMB_ORDER 里按圈排），同时垫高的柱子两两不共边、
     * 碰撞箱不互相推挤；目标格 = 柱子列离首领 1 格时就是它本身，更远时往首领方向挪一格的那个偶数格（柱顶朝它搭一块，各兵的柱子由这些搭路块连起来）。
     * 可用 = 脚、头两格让身体过、不是危险格 / 传送门，脚下是地面或空着能放块。第 k 个之后没有了就从头循环；一个都没有返回 null。
     * 返回 {柱子列 x, z, 目标格 x, z}（世界坐标）。
     * fromY = 这名兵的脚高。还在首领那一层下面的兵（fromY &lt; by − 1）不取「首领那一层已经有地面」的列：那一列上面盖着方块（别人的柱顶、
     * 补上的台面），从下面垫不上来——以前照样分到这种列、钉死只许在这一列垫，一分钟后还有十来个兵在柱脚反复拿名额、搭不上去、让出名额
     *（climb_back.md §2）。这样后来的兵分到的是台面外沿还空着的列，垫上来再走上台面
     */
    public static int[] climbPlan(BlockGrid g, int bx, int by, int bz, int k, int rings, int fromY) {
        java.util.List<int[]> ok = new java.util.ArrayList<>();
        boolean below = fromY < by - 1;
        for (int[] c : CLIMB_ORDER) {
            if (Math.max(Math.abs(c[0]), Math.abs(c[1])) > rings) break;
            if (((c[0] + c[1]) & 1) == 0 || !climbable(g, bx + c[0], by, bz + c[1])) continue;
            if (below && Cell.floor(g.cell(bx + c[0], by - 1, bz + c[1]))) continue;
            ok.add(c);
        }
        if (ok.isEmpty()) return null;
        int[] c = ok.get(Math.floorMod(k, ok.size()));
        int tx = c[0], tz = c[1];
        if (Math.abs(c[0]) + Math.abs(c[1]) > 1) {
            if (Math.abs(c[0]) >= Math.abs(c[1])) tx -= Integer.signum(c[0]);
            else tz -= Integer.signum(c[1]);
            if (!climbable(g, bx + tx, by, bz + tz)) {
                tx = c[0];
                tz = c[1];
            }
        }
        return new int[]{bx + c[0], bz + c[1], bx + tx, bz + tz};
    }

    private static boolean climbable(BlockGrid g, int cx, int by, int cz) {
        int feet = g.cell(cx, by, cz), below = g.cell(cx, by - 1, cz);
        if (!Cell.feet(feet) || Cell.has(feet, Cell.LOW) || !Cell.head(g.cell(cx, by + 1, cz))) return false;
        if (Cell.has(feet | g.cell(cx, by + 1, cz), Cell.AVOID | Cell.PORTAL)) return false;
        return Cell.floor(below) || Cell.has(below, Cell.OPEN) && !Cell.hazard(below) && !Cell.has(below, Cell.WATER | Cell.UNLOADED);
    }

    /** 第 k 个计划的目标格中心（脚高 = 首领脚格），Snapshot.IdleView.Spots.climb */
    public static io.github.noncontextual.playerecho.brain.core.Vec3 climbCell(BlockGrid g, double x, double y, double z, int k, int rings, int fromY) {
        int bx = PathSearch.floor(x), by = PathSearch.floor(y + 0.01), bz = PathSearch.floor(z);
        int[] plan = climbPlan(g, bx, by, bz, k, rings, fromY);
        return plan == null ? null : new io.github.noncontextual.playerecho.brain.core.Vec3(plan[2] + 0.5, by, plan[3] + 0.5);
    }

    /** 首领站立格同层 4 邻相连、现在就站得住的格（Chebyshev r 以内）够不够 need 格（AC-HOME-3：平台，不是柱顶一小簇；AI 助手代定） */
    public static boolean platformAround(BlockGrid g, double x, double y, double z, int r, int need) {
        int bx = PathSearch.floor(x), by = PathSearch.floor(y + 0.01), bz = PathSearch.floor(z);
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        q.add(new int[]{bx, bz});
        seen.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(bx, bz));
        int n = 0;
        int[][] d4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty()) {
            int[] c = q.poll();
            if (++n >= need) return true;
            for (int[] d : d4) {
                int cx = c[0] + d[0], cz = c[1] + d[1];
                if (Math.max(Math.abs(cx - bx), Math.abs(cz - bz)) > r || !seen.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(cx, cz))) continue;
                if (Moves.standable(g, cx, by, cz)) q.add(new int[]{cx, cz});
            }
        }
        return false;
    }

    /** AC-HOME-3 "搭得出去"（AI 助手代定）：往下看几格有没有水 / 岩浆；可放块的支撑最远几步 */
    private static final int BUILD_DEPTH = 6, BUILD_REACH = 4;

    /**
     * 站位 (x, y, z) 所在格能不能搭出去站（AC-HOME-3）：脚、头两格空着、不是危险格 / 水；脚下那格是空气
     *（可以放块）；往下 BUILD_DEPTH 格内碰到地面之前没有水、岩浆或危险格；沿同层 4 邻、脚头都空的格 BUILD_REACH 步内有一格现在就能站。
     * 能就返回格中心（脚高 = y 所在格），否则 null。有没有方块、改地形开不开由调用方判
     */
    public static io.github.noncontextual.playerecho.brain.core.Vec3 buildCell(BlockGrid g, double x, double y, double z) {
        int bx = PathSearch.floor(x), by = PathSearch.floor(y + 0.01), bz = PathSearch.floor(z);
        int f = g.cell(bx, by, bz), h = g.cell(bx, by + 1, bz), below = g.cell(bx, by - 1, bz);
        int bad = Cell.AVOID | Cell.PORTAL | Cell.WATER | Cell.UNLOADED;
        if (!Cell.feet(f) || !Cell.head(h) || Cell.has(f | h, bad | Cell.LOW)) return null;
        if (!Cell.has(below, Cell.OPEN) || Cell.has(below, bad | Cell.LOW)) return null;
        for (int k = 2; k <= BUILD_DEPTH; k++) {
            int c = g.cell(bx, by - k, bz);
            if (Cell.has(c, Cell.WATER | Cell.AVOID)) return null;
            if (Cell.floor(c)) break;
        }
        // 周围两圈（脚下一层到头那层）没有危险格（同 safeSpot：营火、岩浆旁边的坑不算"搭得出去"，AC-IDLE-10）
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 1; dy++)
            if (Cell.has(g.cell(bx + dx, by + dy, bz + dz), Cell.AVOID)) return null;
        // 同层 BFS：站位格到最近一格现在就站得住的格
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        q.add(new int[]{bx, bz, 0});
        seen.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(bx, bz));
        int[][] n = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty()) {
            int[] c = q.poll();
            if (c[2] > 0 && Moves.standable(g, c[0], by, c[1])) return new io.github.noncontextual.playerecho.brain.core.Vec3(bx + 0.5, by, bz + 0.5);
            if (c[2] >= BUILD_REACH) continue;
            for (int[] d : n) {
                int cx = c[0] + d[0], cz = c[1] + d[1];
                if (!seen.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(cx, cz))) continue;
                int cf = g.cell(cx, by, cz), ch = g.cell(cx, by + 1, cz);
                if (!Cell.feet(cf) || !Cell.head(ch) || Cell.has(cf | ch, bad)) continue;
                q.add(new int[]{cx, cz, c[2] + 1});
            }
        }
        return null;
    }
}
