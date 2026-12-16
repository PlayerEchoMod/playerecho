package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * W1 waterSurface（docs/design/nav_batch3.md §2，TODO 4zbk）：bot 不潜（SwimRule 在整个人没入水下时替它按跳，PathFollow 在水里不给疾跑），
 * 只浮在水面上。一列连通的水只有一个节点：上面一格不是「兵能站进去的水格」的那格（水面那格，或顶着天花板时最高的能容身的水格）。
 * 1 格深的水就是水面那格，和改前一样。纯函数，只看格的分类位
 */
public final class SwimSurface {
    private SwimSurface() {}

    public static final boolean ON = true;

    /** 水格 (x, y, z) 上面一格还是兵能站进去的水（有水、能放脚，再上一格能放头）：浮着的兵会在更高那格，这一格不当节点 */
    public static boolean submerged(BlockGrid g, int x, int y, int z) {
        int up = g.cell(x, y + 1, z);
        return Cell.has(up, Cell.WATER) && Cell.feet(up) && Cell.head(g.cell(x, y + 2, z));
    }

    /** 能容身的水格（改前的「水格都可站」口径）：PathFollow.valid 对已到手的 SWIM 步只要求这个 */
    public static boolean waterBody(BlockGrid g, int x, int y, int z) {
        int f = g.cell(x, y, z);
        return Cell.has(f, Cell.WATER) && Cell.feet(f) && Cell.head(g.cell(x, y + 1, z)) && g.bodyClear(x, y, z);
    }

    /** 没找到 */
    public static final int NONE = Integer.MIN_VALUE;

    /**
     * 起点上浮：兵脚那格 (x, y, z) 是水、自己不是节点时，沿这一列往上（中间都是水）至多 CombatNav.SWIM_COLUMN_MAX 格找第一个节点的 y；
     * 脚那格不是水、或找不到为 NONE
     */
    public static int surfaceAbove(BlockGrid g, int x, int y, int z) {
        if (!Cell.has(g.cell(x, y, z), Cell.WATER)) return NONE;
        for (int k = 0; k <= CombatNav.SWIM_COLUMN_MAX; k++) {
            int c = g.cell(x, y + k, z);
            if (!Cell.has(c, Cell.WATER)) return NONE;
            if (g.standable(x, y + k, z)) return y + k;
        }
        return NONE;
    }

    // ---------------- 游泳（docs/design/swimming.md §B）：潜水者的节点规则与换气 ----------------

    /** 游泳姿态（0.6 × 0.6 × 0.6）能待的水格：有水、脚那层能进、不是矮方块（含水台阶 / 半砖不算） */
    public static boolean swimCell(BlockGrid g, int x, int y, int z) {
        int f = g.cell(x, y, z);
        return Cell.has(f, Cell.WATER) && Cell.feet(f) && !Cell.has(f, Cell.LOW);
    }

    /** 这次搜索按潜水者规划（BlockGrid.swim().dive()） */
    public static boolean diver(BlockGrid g) {
        Swim.Caps c = g.swim();
        return c != null && c.dive();
    }

    /** 潜水者的节点：游泳格、上面一格不是游泳格（一列连着的游泳格只取最上面那格；顶着天花板时就是贴着天花板那格，不要求两格高） */
    public static boolean swimNode(BlockGrid g, int x, int y, int z) {
        return swimCell(g, x, y, z) && !swimCell(g, x, y + 1, z);
    }

    /** 包含 (x, y, z) 的那一串连着的游泳格最上面一格的 y（最多往上看 RUN_MAX 格） */
    public static int runTop(BlockGrid g, int x, int y, int z) {
        int t = y;
        while (t - y < RUN_MAX && swimCell(g, x, t + 1, z)) t++;
        return t;
    }

    static final int RUN_MAX = 24;

    /** 脚高 py 那格在节点 (x, sy, z) 正下方且不低于 minY、中间（含脚那格）都是游泳格：潜水者在这一列的水里 */
    static boolean underNode(BlockGrid g, int x, int sy, int z, double py, int minY) {
        int b = PathSearch.floor(py);
        if (b >= sy || b < minY) return false;
        for (int y = b; y < sy; y++) if (!swimCell(g, x, y, z)) return false;
        return true;
    }

    /**
     * 在这一格换不了气：脚在水里、头上那格是水或挡着（浮上来眼睛也出不了水：天花板、冰、桥下、顶着水的两格高节点）。
     * 不在水里的格、水面上方是空气的水格都能换气
     */
    public static boolean covered(BlockGrid g, int x, int y, int z) {
        if (!Cell.has(g.cell(x, y, z), Cell.WATER)) return false;
        int u = g.cell(x, y + 1, z);
        return Cell.has(u, Cell.WATER) || !Cell.head(u);
    }
}
