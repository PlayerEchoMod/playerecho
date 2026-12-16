package io.github.noncontextual.playerecho.brain.control.route;

/**
 * 深浅水的唯一判定（O11 M1；docs/research/o11_change_inventory_1120.md §3.3 第 6 行）：脚在 (x, y, z) 那一格时这一列的水深档。
 * 脚那格和脚下一格按游泳格（SwimSurface.swimCell：含水台阶 / 半砖等矮方块不算，站得上去）判，头那格按含水判
 * （11-20 AI 助手裁决：WaterExit 出水、目的地不落深水、站位检查、SwimControl 支撑判定同用这一口径）。
 * 格子只经 {@link Cells} 读（nav/BlockGrid 实现它）：依赖只从 nav 指向这里（11-20 拆 M1 ↔ nav 环）。
 */
public final class WaterDepth {
    private WaterDepth() {}

    /** 判深浅要读的两样格子事实 */
    public interface Cells {
        /** (x, y, z) 是游泳格：含水、脚能进、不是矮方块（含水台阶 / 半砖站得上去，不算） */
        boolean swimCell(int x, int y, int z);

        /** (x, y, z) 含水 */
        boolean waterCell(int x, int y, int z);
    }

    public enum Depth {
        /** 脚那格不是水 */
        DRY,
        /** 脚在水里、脚下一格不是水（站在底上）、头那格不是水：踩着底蹚水，眼睛在水外 */
        SHALLOW,
        /** 站在底上但头那格是水：站着眼睛在水下 */
        DEEP,
        /** 脚下一格也是水：没有底，要游 / 漂 */
        SWIM
    }

    public static Depth of(Cells g, int x, int y, int z) {
        return classify(g.swimCell(x, y, z), g.swimCell(x, y - 1, z), g.waterCell(x, y + 1, z));
    }

    /** 脚那格是游泳格、头那格是水（不论脚下有没有底） */
    public static boolean headUnder(Cells g, int x, int y, int z) {
        Depth d = of(g, x, y, z);
        return d == Depth.DEEP || d == Depth.SWIM && g.waterCell(x, y + 1, z);
    }

    private static Depth classify(boolean feet, boolean below, boolean head) {
        if (!feet) return Depth.DRY;
        if (below) return Depth.SWIM;
        return head ? Depth.DEEP : Depth.SHALLOW;
    }
}
