package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 气的预算（docs/design/swimming.md §C）：规划时一段水下能走多久、游的时候什么时候必须先去换气、潜下去之前要不要先在水面补气，
 * 三处用同一套算法（同一判断只写一处）。纯函数。
 * <p>原版（swimming.md §1.5）：getMaxAir 300；眼睛在水里（且眼睛那格不是气泡柱）每 tick getNextAirUnderwater：
 * 有水下呼吸（OXYGEN_BONUS = i &gt; 0）时以 1 / (i + 1) 的概率掉 1，否则掉 1；掉到 −20 时置 0、受 2 点溺水伤害；
 * 眼睛出水（或在气泡柱里）每 tick +4，到 300 为止。
 */
public final class AirBudget {
    private AirBudget() {}

    /** 有水下呼吸时按期望寿命的这个比例算（每 tick 掉不掉是独立抽样，600 tick 的标准差约 4%；留出 3 个标准差） */
    static final double SAFETY = 0.85;
    /** 出水每 tick 回 4 */
    public static final int REFILL = 4;

    /** 剩下 air 能在水下再待多少 tick（到 0 为止；−20 前的 20 tick 不算，当作额外余量） */
    public static double ticks(int air, double oxygenBonus) {
        double a = Math.max(0, air);
        return oxygenBonus > 0 ? a * (1 + oxygenBonus) * SAFETY : a;
    }

    /** 规划：一段换不了气的水下路最多多少 tick（满气出发，减余量） */
    public static int planBudget(int maxAir, double oxygenBonus, int margin) {
        return (int) Math.max(0, ticks(maxAir, oxygenBonus) - margin);
    }

    /** 规划的起点标签：兵现在已经用掉的那一段（满气减现在的气，折成同一口径） */
    public static int startWet(int air, int maxAir, double oxygenBonus) {
        return (int) Math.max(0, Math.ceil(ticks(maxAir, oxygenBonus) - ticks(air, oxygenBonus)));
    }

    /** 游的时候：剩下的气不够游到最近的换气处再加余量 → 现在就去换气（压过赶路） */
    public static boolean mustSurface(int air, double oxygenBonus, int margin, double ticksToAir) {
        return ticks(air, oxygenBonus) <= ticksToAir + margin;
    }

    /** 在能换气的地方、前面那段水下要 need tick：气不够 need + 余量就先在这里补（气已满不补） */
    public static boolean topUp(int air, int maxAir, double oxygenBonus, int margin, double need) {
        return air < maxAir && ticks(air, oxygenBonus) < need + margin;
    }

    /** 换气到哪里为止（滞回）：够前面那段 + 两倍余量，或补满 */
    public static boolean refilled(int air, int maxAir, double oxygenBonus, int margin, double need) {
        return air >= maxAir || ticks(air, oxygenBonus) >= need + 2.0 * margin;
    }
}
