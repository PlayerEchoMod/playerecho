package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 游泳能力（docs/design/swimming.md）：档表、规划用的能力参数。纯数据，不读 Minecraft。
 */
public final class Swim {
    private Swim() {}

    public static final boolean ON = true;

    /**
     * 一档能做的（swimming.md §E 档表，AI 助手代定）：sprintSwim = 赶路时用疾跑游泳（潜泳姿态，按朝向在三维里游）；
     * dive = 规划水下的路（一格高的游泳姿态格、潜入 / 上浮边：桥下、冰下、水下通道、瀑布 / 上升气泡柱）；
     * margin = 气的余量（tick）：规划一段水下时预留、游到一半气只剩「到换气处 + 余量」就先去换气
     */
    public record Tier(boolean sprintSwim, boolean dive, int margin) {}

    private static final Tier[] TIERS = {
            new Tier(false, false, 160),
            new Tier(true, false, 160),
            new Tier(true, true, 100),
            new Tier(true, true, 40),
    };

    public static Tier tier(int t) {
        return TIERS[Math.max(0, Math.min(3, t))];
    }

    /**
     * 规划用（BlockGrid.swim）：dive = 这次搜索按潜水者的节点规则（一列游泳格取最上面那格，不要求两格高）并出潜入 / 上浮边；
     * budget = 一段换不了气的水下路最多多少 tick（PathSearch 的气标签上限）；startWet = 起点已经在水下待了多少 tick（折成标签）；
     * ticksPerBlock = 水里每格的代价（tick）
     */
    public record Caps(boolean dive, int budget, int startWet, double ticksPerBlock) {}

    /** 疾跑游泳每格 tick（route/Primitives.SPRINT_SWIM 的别名，推导见那里） */
    public static final double SPRINT_SWIM = io.github.noncontextual.playerecho.brain.control.route.Primitives.SPRINT_SWIM;
}
