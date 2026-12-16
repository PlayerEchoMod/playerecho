package io.github.noncontextual.playerecho.brain.core;

/**
 * 按人数放大的半径（作者 11-13「按士兵数量分配搭高格子和平台半径」「都改！最好看看哪些能统一」）：同一首领、同一世界的兵数 n 给一个倍数，
 * 三处共用——跟随时围着首领站的距离（空闲站位 home.extra）、等搭上去名额的兵站的那一圈（Navigator RING_*）、
 * 首领在柱顶时兵搭上去的那一片的圈数（platformRadius）。往上搭的名额另按人数的比例给（ClimbSlotTable 的 share），用的是同一处要往上搭的人数。
 * n ≤ REF 时倍数 1（现行的站位分布按约 30 人的队伍调过）；更多时按 √(n / REF)：站的面积跟人数成正比。
 * n 向上取到 STEP 的倍数：死一两个兵倍数不变，站位不来回挪。
 */
public final class Crowd {
    public static final int REF = 30, STEP = 10;
    public static boolean ON = true;

    private Crowd() {}

    /** 首领在柱顶时兵搭上去的那一片（ClimbGeometry.climbPlan 的柱子列）取到切比雪夫第几圈：原来固定 4 圈 */
    public static final int PLATFORM_MIN = 4, PLATFORM_MAX = 10;

    /**
     * 柱顶平台半径：r 圈内能当柱子列的格（与首领列曼哈顿距离为奇数）有 2r(r + 1) 个——4 圈 40 个，80 个兵时第 41 名起和别人撞同一列、
     * 同一个目标格，一分钟只上去 32–38 个（作者 11-13）。取够每人一列的最小圈数，不小于 PLATFORM_MIN、不大于 PLATFORM_MAX（220 列）
     */
    public static int platformRadius(int n) {
        int r = PLATFORM_MIN;
        if (!ON) return r;
        while (r < PLATFORM_MAX && 2 * r * (r + 1) < n) r++;
        return r;
    }

    public static double scale(int n) {
        if (!ON) return 1;
        int q = (Math.max(0, n) + STEP - 1) / STEP * STEP;
        return q <= REF ? 1 : Math.sqrt((double) q / REF);
    }
}
