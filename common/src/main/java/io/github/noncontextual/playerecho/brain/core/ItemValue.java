package io.github.noncontextual.playerecho.brain.core;

/**
 * 共享效用因子：物品边际价值 / 稀缺价（docs/design/utility_factors_1209.md §一）。
 * 存量越少单件边际价值越高，存量溢出后趋近于 0；统一供食物稀缺价、珍珠消耗代价、主动拾取与腾格丢弃共享。
 * <p>SA1210 §9：「这名兵此刻第 N 个 X 值多少」只在这里算。带 {@link Snapshot.InventoryView} 的重载把兵的个体参数算进去
 * （目前是长效隐身喷溅 INVIS_POTION：续隐身的兵按 invisValue / invisKeep，不续的同普通药水）；不带的按缺省兵，签名不变。
 */
public final class ItemValue {
    private ItemValue() {}

    /** floor：高存量端的底（SA1210 §9.1），marginal = floor + (base − floor) / (1 + decay · 超出 anchor 的件数）；0 = 照旧趋近 0 */
    record Curve(double base, int anchor, double decay, double floor) {
        Curve(double base, int anchor, double decay) { this(base, anchor, decay, 0); }
    }

    private static Curve curve(String kind) {
        return ItemCategories.get().value(kind);
    }

    /** 本兵的曲线：续隐身的兵的长效隐身喷溅按宿主填的个体参数，其余同缺省 */
    private static Curve curve(String kind, Snapshot.InventoryView inv) {
        if (inv != null && inv.invisValue > 0 && "INVIS_POTION".equalsIgnoreCase(kind)) return new Curve(inv.invisValue, inv.invisKeep, 0.15);
        return curve(kind);
    }

    /** 持有 n 件时，第 (n + 1) 件的边际价值（n >= 0） */
    public static double marginal(String kind, int have) {
        return marginal(kind, have, null);
    }

    /** 同上，按这名兵（inv = null 即缺省兵） */
    public static double marginal(String kind, int have, Snapshot.InventoryView inv) {
        Curve c = curve(kind, inv);
        int over = Math.max(0, Math.max(0, have) - c.anchor);
        return c.floor + (c.base - c.floor) / (1.0 + c.decay * over);
    }

    /** 消耗 1 件的稀缺代价：当前持有 count 件（count >= 1），消耗后剩 count - 1 件的边际价值 */
    public static double consumeCost(String kind, int count) {
        return marginal(kind, Math.max(0, count - 1));
    }

    /** 捡起 addCount 件的总边际增益（分段累加，防止大堆叠虚高） */
    public static double pickupGain(String kind, int have, int addCount) {
        return pickupGain(kind, have, addCount, null);
    }

    public static double pickupGain(String kind, int have, int addCount, Snapshot.InventoryView inv) {
        if (addCount <= 0) return 0;
        int n = Math.min(addCount, 64);
        double sum = 0;
        for (int i = 0; i < n; i++) sum += marginal(kind, have + i, inv);
        return sum;
    }

    /** 丢弃 dropCount 件的总边际损失 */
    public static double dropLoss(String kind, int have, int dropCount) {
        return dropLoss(kind, have, dropCount, null);
    }

    public static double dropLoss(String kind, int have, int dropCount, Snapshot.InventoryView inv) {
        if (dropCount <= 0) return 0;
        int remain = Math.max(0, have - dropCount);
        return pickupGain(kind, remain, Math.min(dropCount, Math.max(0, have)), inv);
    }

    /** 这名兵丢掉背包第 slot 格整组的边际损失（腾格、存放、脱甲兜底共用） */
    public static double slotLoss(Snapshot.InventoryView inv, int slot) {
        String k = inv.mainKinds[slot];
        return k == null ? 0 : dropLoss(k, inv.kindCount(k), Math.max(1, inv.mainCounts[slot]), inv);
    }
}
