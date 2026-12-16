package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 走位按键的悬崖判定（AC-EDGE-1，docs/NAVIGATION.md §9）：按碰撞箱判支撑，不按身体中心。原版玩家只要碰撞箱有一角还压在方块上就不会掉，
 * 反过来身体中心已越过格边、碰撞箱靠 0.3 的边挂着时，"前方 0.6 格还是自己这一格"不能当作安全（0.7.8 的漏洞，录像 GYmBMSR7SqM）。
 */
public final class EdgeSupport {
    /** 玩家碰撞箱半宽 */
    public static final double HALF = 0.3;
    /** 碰撞箱沿按键方向前推这么远仍有支撑才按：0.9 = 碰撞箱前沿停在格边上（与 0.7.8 的"中心前方 0.6 格"在平地格中间出发时等价） */
    public static final double AHEAD = 0.9;
    /** 按住潜行且已是潜行姿态时（原版 clipAtLedge 不让走下边缘）：前推 0.35，碰撞箱最多探出格边 0.25 */
    public static final double AHEAD_SNEAK = 0.35;

    private EdgeSupport() {}

    /** dropDepth 的「摔不到底」：没有碰撞的危险格、往下 maxFallWater 格内没有落脚处 */
    public static final int BOTTOMLESS = Integer.MAX_VALUE;

    /**
     * 这一列在脚高 y 走进去会摔超过 maxFall（往下看到 maxFallWater 找可站处；落点是水不算；脚那格挡身体 = 墙，不算悬崖）。
     * 与 0.7.8 Navigator.hazardAhead 的单列判定逐项相同；按 dropDepth 判（melee_edge_1207 §2.4）
     */
    public static boolean dropColumn(BlockGrid g, int bx, int y, int bz, int maxFall, int maxFallWater) {
        return dropDepth(g, bx, y, bz, maxFallWater) > maxFall;
    }

    /**
     * 这一列在脚高 y 走进去往下落几格：墙、水、门格 = 0；没有碰撞的危险格、maxFallWater 内没有落脚处 = BOTTOMLESS（melee_edge_1207 §2.4）。
     * 脚下一格是不能站的地面（高台阶、栏杆一类）记 k + 1
     */
    public static int dropDepth(BlockGrid g, int bx, int y, int bz, int maxFallWater) {
        if (!Cell.feet(g.cell(bx, y, bz))) return 0;
        for (int k = 0; k <= maxFallWater; k++) {
            // 跟首领过门时放开的门格：落下去先碰到门、当场传送，门下的岩浆 / 深坑不算悬崖（portal_follow_2 §3.3）
            if (g.terminal(bx, y - k, bz)) return 0;
            if (Moves.standable(g, bx, y - k, bz)) return Cell.has(g.cell(bx, y - k, bz), Cell.WATER) ? 0 : k;
            int below = g.cell(bx, y - k - 1, bz);
            if (Cell.has(below, Cell.WATER)) return 0;
            // 有碰撞的危险方块（岩浆块，SOLID | AVOID）：落下去会站在它上面，不是悬崖（N26：脚下是岩浆块算悬崖 → 强制潜行、方向键全被拦，兵蹲在上面不走）；
            // 别踩上去由寻路代价与身体扫掠管。没有碰撞的危险格（岩浆、火）照旧算悬崖
            if (Cell.has(below, Cell.SOLID) && Cell.hazard(below)) return k;
            if (!Cell.feet(below)) return Cell.hazard(below) || !Cell.floor(below) && !Cell.has(below, Cell.TALL) ? BOTTOMLESS : k + 1;
        }
        return BOTTOMLESS;
    }

    /**
     * 往脚下扔的喷溅药落不落得到脚下（N35，AC-SPLASH-EDGE-1）：瓶子从眼睛沿身体中心那一列往下掉，再水平漂 (dx, dz)。中心列与落点列脚下 1 格内都有地面
     * （不是 maxFall 1 的悬崖）= 落得到，返回 null；否则返回碰撞箱四角压着的、有地面的列里离中心最近的那一列中心（脚高 y），没有也 null。
     * 靠边潜行时中心可以越出格边 0.3 格（碰撞箱挂着），朝外低头 80° 的瓶子还会再往前漂约 0.25 格：这两种都落到下面去了
     */
    public static io.github.noncontextual.playerecho.brain.core.Vec3 splashStep(BlockGrid g, double x, int y, double z, double dx, double dz) {
        if (!dropColumn(g, floor(x), y, floor(z), 1, 1) && !dropColumn(g, floor(x + dx), y, floor(z + dz), 1, 1)) return null;
        io.github.noncontextual.playerecho.brain.core.Vec3 best = null;
        double bestD = Double.MAX_VALUE;
        double e = 1e-4;
        for (double cx : new double[]{x - HALF + e, x + HALF - e}) {
            for (double cz : new double[]{z - HALF + e, z + HALF - e}) {
                int bx = floor(cx), bz = floor(cz);
                if (dropColumn(g, bx, y, bz, 1, 1)) continue;
                double d = Math.hypot(bx + 0.5 - x, bz + 0.5 - z);
                if (d < bestD) {
                    bestD = d;
                    best = new io.github.noncontextual.playerecho.brain.core.Vec3(bx + 0.5, y, bz + 0.5);
                }
            }
        }
        return best;
    }

    /** 碰撞箱中心挪到 (x, z) 时四个底角所在的列里有没有一列不是悬崖 */
    public static boolean supportedAt(BlockGrid g, double x, int y, double z, int maxFall, int maxFallWater) {
        double e = 1e-4;
        for (double cx : new double[]{x - HALF + e, x + HALF - e}) {
            for (double cz : new double[]{z - HALF + e, z + HALF - e}) {
                if (!dropColumn(g, floor(cx), y, floor(cz), maxFall, maxFallWater)) return true;
            }
        }
        return false;
    }

    /** 沿单位方向前推时逐段验证支撑；底角跨列才可能改变支撑，不能用固定步长漏掉短缺口。 */
    public static boolean cliffAhead(BlockGrid g, double x, int y, double z, double ux, double uz, double ahead, int maxFall, int maxFallWater) {
        double[] cuts = new double[2 + 2 * (int) Math.ceil(Math.abs(ux) * ahead) + 2 * (int) Math.ceil(Math.abs(uz) * ahead)];
        cuts[0] = 0;
        cuts[1] = ahead;
        double r = HALF - 1e-4;
        int n = crossings(cuts, 2, x - r, ux, ahead);
        n = crossings(cuts, n, x + r, ux, ahead);
        n = crossings(cuts, n, z - r, uz, ahead);
        n = crossings(cuts, n, z + r, uz, ahead);
        java.util.Arrays.sort(cuts, 0, n);
        double last = 0;
        for (int i = 1; i < n; i++) {
            if (cuts[i] - last <= 1e-10) continue;
            double t = (last + cuts[i]) * 0.5;
            if (!supportedAt(g, x + ux * t, y, z + uz * t, maxFall, maxFallWater)) return true;
            last = cuts[i];
        }
        return !supportedAt(g, x + ux * ahead, y, z + uz * ahead, maxFall, maxFallWater);
    }

    private static int crossings(double[] cuts, int n, double origin, double velocity, double ahead) {
        if (Math.abs(velocity) < 1e-12) return n;
        int step = velocity > 0 ? 1 : -1;
        int boundary = floor(origin) + (step > 0 ? 1 : 0);
        for (double t = (boundary - origin) / velocity; t < ahead; t = ((boundary += step) - origin) / velocity)
            if (t > 0) cuts[n++] = t;
        return n;
    }

    static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    /** 身体中心离某条格边 ≤ within，且越过那条边的那一列是悬崖（dropColumn） */
    public static boolean nearEdge(BlockGrid g, double x, int y, double z, double within, int maxFall, int maxFallWater) {
        int bx = floor(x), bz = floor(z);
        double fx = x - bx, fz = z - bz;
        return 1 - fx <= within && dropColumn(g, bx + 1, y, bz, maxFall, maxFallWater)
                || fx <= within && dropColumn(g, bx - 1, y, bz, maxFall, maxFallWater)
                || 1 - fz <= within && dropColumn(g, bx, y, bz + 1, maxFall, maxFallWater)
                || fz <= within && dropColumn(g, bx, y, bz - 1, maxFall, maxFallWater);
    }

    /** 珍珠落点往空侧偏的距离（格） */
    public static final double LAND_SHIFT = 0.15;

    /**
     * 珍珠落点（落到 (x, y, z) 这一格）的瞄准偏移（AC-STUCK-4）：正交邻列在落点高度或上一格挡身体（柱子、墙）时，瞄准点往对面偏 LAND_SHIFT；
     * 两面都挡不偏。偏完离任何邻列 ≥ 0.5 − 0.15 = 0.35 格、离挡着的那面 ≥ 0.65 格（瞄准误差、弧线擦边时传送后碰撞箱不容易嵌进柱子侧面）
     */
    public static double[] landingOffset(BlockGrid g, int x, int y, int z) {
        boolean w = blocks(g, x - 1, y, z), e = blocks(g, x + 1, y, z), n = blocks(g, x, y, z - 1), s = blocks(g, x, y, z + 1);
        return new double[]{(w ? LAND_SHIFT : 0) - (e ? LAND_SHIFT : 0), (n ? LAND_SHIFT : 0) - (s ? LAND_SHIFT : 0)};
    }

    private static boolean blocks(BlockGrid g, int x, int y, int z) {
        int f = g.cell(x, y, z);
        return !Cell.feet(f) || Cell.has(f, Cell.LOW) || !Cell.head(g.cell(x, y + 1, z));
    }
}
