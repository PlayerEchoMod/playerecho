package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

/**
 * 潜水者的水里移动（docs/design/swimming.md §B）：只在列与列的边界加边，不给开阔水域加节点。
 * <ul>
 * <li>平移：相邻列在同一高度也是节点（游泳姿态一格高就过得去：桥下、冰下、一格高的水下缝），水平游过去；斜着走要两个拐角格也是游泳格</li>
 * <li>上浮进邻列：相邻列这一高度是游泳格、它那一串的顶更高（瀑布、上升气泡柱、从冰下的缝里出来）→ 平移一格再沿那一列游上去，
 *     中途有下沉气泡柱（岩浆块）不走</li>
 * <li>潜入邻列：相邻列这一高度过不去（桥、冰面、墙）→ 沿自己这一列往下找第一层两边都是游泳格的高度，从那里横过去、再浮到那一串的顶</li>
 * </ul>
 * 节点照旧只是每一串游泳格的顶（{@link SwimSurface#swimNode}），所以开阔水面的节点数与 W1 相同；水下待多久由 PathSearch 的气标签管。
 */
public final class SwimMoves {
    private SwimMoves() {}

    /** 往下最多找几层开口 */
    public static final int DIVE_MAX = 8;

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    /** (x, y, z) 是潜水者的水节点；边的代价 = 游过的格数 × ticksPerBlock（竖直格与水平格同价，斜着 √2） */
    public static void expand(BlockGrid g, int x, int y, int z, Moves.Sink out) {
        expand(g, null, x, y, z, out);
    }

    /** 同上；p 非 null 时另出「沿自己这一列潜下去、从旁边出水」的边（R1126 H11，见 {@link #diveOut}） */
    public static void expand(BlockGrid g, NavParams p, int x, int y, int z, Moves.Sink out) {
        double t = g.swim().ticksPerBlock();
        if (p != null) diveOut(g, p, x, y, z, t, out);
        for (int[] d : DIRS) {
            int nx = x + d[0], nz = z + d[1];
            boolean diag = d[0] != 0 && d[1] != 0;
            if (SwimSurface.swimCell(g, nx, y, nz)) {
                if (diag && !(SwimSurface.swimCell(g, nx, y, z) && SwimSurface.swimCell(g, x, y, nz))) continue;
                int top = SwimSurface.runTop(g, nx, y, nz);
                if (top == y) out.edge(nx, y, nz, t * (diag ? Math.sqrt(2) : 1), Moves.Kind.SWIM, null);
                else if (!diag && !downdraft(g, nx, y, top, nz)) out.edge(nx, top, nz, t * (1 + top - y), Moves.Kind.SWIM, null);
                continue;
            }
            if (diag) continue;
            for (int k = 1; k <= DIVE_MAX; k++) {
                int ly = y - k;
                if (!SwimSurface.swimCell(g, x, ly, z)) break;
                if (!SwimSurface.swimCell(g, nx, ly, nz)) continue;
                int top = SwimSurface.runTop(g, nx, ly, nz);
                if (!downdraft(g, nx, ly, top, nz)) out.edge(nx, top, nz, t * (k + 1 + top - ly), Moves.Kind.SWIM, null);
                break;
            }
        }
    }

    /**
     * R1126 H11：沿自己这一列往下游 k 格（中途都是游泳格），旁边那一列这一高度是干的、身体进得去：走出去（能站）或落下去（Moves.dropTo）。
     * 每个方向只出最浅的一条；k 受一口气限制（(k + 1) 格 × 每格 tick ≤ 规划的气预算，会淹死的不出），代价 = (k + 1) × 每格 tick + 落下的 tick
     */
    static void diveOut(BlockGrid g, NavParams p, int x, int y, int z, double t, Moves.Sink out) {
        int kMax = (int) Math.floor(g.swim().budget() / t) - 1;
        boolean[] done = new boolean[4];
        int left = 4;
        for (int k = 1; k <= kMax && left > 0; k++) {
            int ly = y - k;
            if (!SwimSurface.swimCell(g, x, ly, z)) return;
            for (int i = 0; i < 4; i++) {
                if (done[i]) continue;
                int nx = x + DIRS[i][0], nz = z + DIRS[i][1];
                int c = g.cell(nx, ly, nz);
                if (Cell.has(c, Cell.WATER) || !Moves.body(g, nx, ly, nz)) continue;
                done[i] = true;
                left--;
                if (g.standable(nx, ly, nz)) out.edge(nx, ly, nz, t * (k + 1), Moves.Kind.SWIM, null);
                else {
                    int f = Moves.dropTo(g, p, nx, ly, nz);
                    if (f > 0) out.edge(nx, ly - f, nz, t * (k + 1) + Moves.fallTicks(f), Moves.Kind.SWIM, null);
                }
            }
        }
    }

    /** (x, z) 这一列 from..to−1 有下沉气泡柱（岩浆块上）：往上游不过去 */
    static boolean downdraft(BlockGrid g, int x, int from, int to, int z) {
        for (int y = from; y < to; y++) if (Cell.has(g.cell(x, y, z), Cell.DOWNDRAFT)) return true;
        return false;
    }
}
