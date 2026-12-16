package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 原版挖掘速度的纯算术部分（PlayerEntity.getBlockBreakingSpeed + AbstractBlock.calcBlockBreakingDelta，1.21.11；docs/NAVIGATION.md §8.2）：
 * 工具倍率 &gt; 1 时加效率（等级² + 1）；急迫 × (1 + 0.2 × (等级 + 1))；挖掘疲劳按等级 0.3 / 0.09 / 0.0027 / 8.1e-4；× 破坏速度属性；
 * 在水下 × 水下挖掘速度属性；不在地上 ÷ 5。进度 = 速度 ÷ 硬度 ÷ (能采集 30 : 100)。读物品 / 效果 / 属性的部分在 McBlockGrid.breakDelta
 */
public final class BreakSpeed {
    private BreakSpeed() {}

    /** 单击即破时 START 就完成，否则从下一 tick 开始累计。 */
    public static int holdTicks(double delta) {
        int n = ticks(delta);
        return n == 1 || n == BlockGrid.NO_BREAK ? n : n + 1;
    }

    /** haste / fatigue = 效果等级（amplifier），没有为 −1 */
    public static double delta(double toolSpeed, int efficiency, int haste, int fatigue, double breakSpeed,
                               boolean submerged, double submergedSpeed, boolean onGround, double hardness, boolean harvest) {
        if (hardness < 0) return 0;
        if (hardness == 0) return 1;
        double speed = toolSpeed;
        if (speed > 1 && efficiency > 0) speed += efficiency * efficiency + 1;
        if (haste >= 0) speed *= 1 + (haste + 1) * 0.2;
        if (fatigue >= 0) speed *= switch (fatigue) {
            case 0 -> 0.3;
            case 1 -> 0.09;
            case 2 -> 0.0027;
            default -> 8.1e-4;
        };
        speed *= breakSpeed;
        if (submerged) speed *= submergedSpeed;
        if (!onGround) speed /= 5;
        return speed / hardness / (harvest ? 30 : 100);
    }

    /** 每 tick 进度 → 挖完要几 tick（原版进度累计到 1 当 tick 破坏）；进度 ≤ 0 为 {@link BlockGrid#NO_BREAK} */
    public static int ticks(double delta) {
        if (!(delta > 0)) return BlockGrid.NO_BREAK;
        double t = Math.ceil(1 / delta - 1e-9);
        return t >= BlockGrid.NO_BREAK ? BlockGrid.NO_BREAK : Math.max(1, (int) t);
    }
}
