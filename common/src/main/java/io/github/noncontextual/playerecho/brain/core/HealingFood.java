package io.github.noncontextual.playerecho.brain.core;

/**
 * 食物与进食统一效用函数（docs/design/utility_factors_1209.md §二 #1）。
 * 正向：回血增量 + 饱食度增量 + 饱和度增量 + 吸收增量 + 高爆发威胁下的抗性增量；
 * 负向：进食耗时 × 窗口暴露风险 + 物品稀缺消耗价（ItemValue.consumeCost）。
 * 保留 healGain / healUtility / healPays 供 Sustain / AirEscape / GapTechnique 共享，兼容既有单测。
 */
public final class HealingFood {
    private HealingFood() {}

    /** replay_fix_1121 B1：原版一口的回血（再生）与吸收量，普通 / 附魔金苹果 */
    private static final double APPLE_REGEN = 4, APPLE_ABSORB = 4, ENCHANTED_REGEN = 16, ENCHANTED_ABSORB = 16;
    /** 饱食/饱和度增量 */
    private static final double FOOD_HUNGER = 8, FOOD_SAT = 12.8;
    private static final double APPLE_HUNGER = 4, APPLE_SAT = 9.6;
    /** replay_fix_1121 B1：普通金苹果基础物品价（生命点） */
    private static final double HEAL_PRICE = 1;
    /** 附魔金抗性 I 在高爆发威胁下的等价收益、吃食暴露风险惩罚系数 */
    private static final double RES_BURST_GAIN = 14.0, OPEN_RISK_PENALTY = 8.0;

    public enum Kind { FOOD, GOLDEN_APPLE, ENCHANTED_APPLE }

    /**
     * 统一食物效用 U(f)：
     * 正项 = 缺血补回 + 吸收边际增量 + 饱食/饱和边际增量 + 高爆发威胁 × 抗性边际增量
     * 负项 = 使用时间暴露代价（openRisk）+ 物品稀缺消耗价
     */
    public static double foodUtility(Snapshot s, Kind kind, double openRisk) {
        if (s == null || kind == null) return Double.NEGATIVE_INFINITY;
        double missingHp = Math.max(0, s.self.maxHp - s.self.hp);
        double missingFood = Math.max(0, 20 - s.self.food);
        double burst = BurstThreat.level(s);
        // 吸收盾在无爆发威胁时边际权重较低，高爆发时满额计入，防止低危局面误选附魔金
        double absWeight = 0.25 + 0.75 * burst;
        boolean hasRes = resisting(s);

        double hpGain = 0, absorbGain = 0, foodGain = 0, satGain = 0, resGain = 0, cost;
        switch (kind) {
            case FOOD -> {
                if (!s.inv.has(ItemIds.FOOD) || missingFood <= 0) return Double.NEGATIVE_INFINITY;
                int count = Math.max(1, s.inv.count(ItemIds.FOOD));
                foodGain = Math.min(missingFood, FOOD_HUNGER) * 0.65;
                satGain = (missingFood > 0 ? Math.min(missingFood, FOOD_SAT) * 0.20 : 0);
                cost = ItemValue.consumeCost(ItemIds.FOOD, count) * 0.5;
            }
            case GOLDEN_APPLE -> {
                if (!plain(s)) return Double.NEGATIVE_INFINITY;
                int count = Math.max(1, s.inv.count(ItemIds.GOLDEN_APPLE));
                hpGain = Math.min(missingHp, APPLE_REGEN);
                absorbGain = Math.max(0, APPLE_ABSORB - s.self.absorption) * absWeight;
                foodGain = Math.min(missingFood, APPLE_HUNGER) * 0.35;
                satGain = (missingFood > 0 ? Math.min(missingFood, APPLE_SAT) * 0.10 : 0);
                cost = HEAL_PRICE / count;
            }
            case ENCHANTED_APPLE -> {
                if (!s.inv.has(ItemIds.HEAL_ENCHANTED)) return Double.NEGATIVE_INFINITY;
                int count = Math.max(1, s.inv.count(ItemIds.ENCHANTED_APPLE));
                hpGain = Math.min(missingHp, ENCHANTED_REGEN);
                absorbGain = Math.max(0, ENCHANTED_ABSORB - s.self.absorption) * absWeight;
                foodGain = Math.min(missingFood, APPLE_HUNGER) * 0.35;
                satGain = (missingFood > 0 ? Math.min(missingFood, APPLE_SAT) * 0.10 : 0);
                // 已有抗性时不重复计抗性收益，自然避免连吃附魔金
                resGain = hasRes ? 0 : burst * RES_BURST_GAIN;
                // 高稀缺保命价（保底 10 + 存量敏感曲线）：库存越少越惜用，堆叠充足时也不至于在低危/逃逸线以上误选附魔金
                cost = 10.0 + 0.6 * ItemValue.consumeCost(ItemIds.ENCHANTED_APPLE, count);
            }
            default -> {
                return Double.NEGATIVE_INFINITY;
            }
        }
        double timePenalty = Math.clamp(openRisk, 0, 1) * OPEN_RISK_PENALTY;
        return hpGain + absorbGain + foodGain + satGain + resGain - timePenalty - cost;
    }

    /**
     * 在两种金苹果中按统一效用选更优者（尊重每兵 heal.enchantedApple 习惯偏置，不与习惯冲突）：
     * - save：不优先附魔金（仅在普通金不可用时才考虑）
     * - emergency / topUp：按统一效用对比附魔金 vs 普通金，高爆发/低血且未带抗性时附魔金自然胜出，已带抗性+高吸收时不连吃
     */
    public static boolean preferEnchanted(Snapshot s, String habit, double openRisk) {
        if (s == null || !s.inv.has(ItemIds.HEAL_ENCHANTED)) return false;
        if ("save".equals(habit)) return false;
        double uEnch = foodUtility(s, Kind.ENCHANTED_APPLE, openRisk);
        if (uEnch <= 0) return false;
        if (!plain(s)) return true;
        double uPlain = foodUtility(s, Kind.GOLDEN_APPLE, openRisk);
        return uEnch > uPlain;
    }

    /** replay_fix_1121 B1：为回血吃下一口的效用 = 收益（补得上的缺血）− 物品价；身上没有金苹果为 −∞ */
    public static double healUtility(Snapshot s) {
        boolean plain = plain(s);
        if (!plain && !s.inv.has(ItemIds.HEAL_ENCHANTED)) return Double.NEGATIVE_INFINITY;
        if (plain) return healGain(s) - HEAL_PRICE / Math.max(1, s.inv.count(ItemIds.GOLDEN_APPLE));
        // 仅剩附魔金苹果时：若已带抗性且吸收充足，走统一效用避免连吃；否则按唯一回血手段放行
        if (buffed(s)) return foodUtility(s, Kind.ENCHANTED_APPLE, 0);
        return healGain(s) - HEAL_PRICE / Math.max(1, s.inv.count(ItemIds.ENCHANTED_APPLE));
    }

    /** 身上有普通金苹果（#heal 也认附魔金苹果，所以只带附魔的时候 has(HEAL) 也为真；C4 HEALONE1212，constraints_audit_1212.md） */
    public static boolean plain(Snapshot s) {
        return s.inv.has(ItemIds.GOLDEN_APPLE) || s.inv.has(ItemIds.HEAL) && (!s.inv.has(ItemIds.HEAL_ENCHANTED)
                || s.inv.slotOf(ItemIds.HEAL) != s.inv.slotOf(ItemIds.HEAL_ENCHANTED));
    }

    /** 已有抗性 */
    public static boolean resisting(Snapshot s) {
        return s.self.resistance >= 0 || s.buff.resistanceTicks > 100;
    }

    /** 附魔金苹果的效果还在：有抗性且吸收 ≥ 12（再吃一个附魔的白吃） */
    public static boolean buffed(Snapshot s) {
        return resisting(s) && s.self.absorption >= 12;
    }

    /** replay_fix_1121 B1 / W5 11-23：一口能补上的缺血与吸收（红心与吸收分开算） */
    public static double healGain(Snapshot s) {
        boolean plain = plain(s);
        double regen = plain ? APPLE_REGEN : ENCHANTED_REGEN, absorb = plain ? APPLE_ABSORB : ENCHANTED_ABSORB;
        return Math.min(Math.max(0, s.self.maxHp - s.self.hp), regen) + Math.max(0, absorb - s.self.absorption);
    }

    /** 吃一口的 tick 数（原版 32）；再生 II 每 tick 回的血（每 25 tick 1 点 → 0.04） */
    public static final int EAT_TICKS = 32;
    static final double REGEN_RATE = 0.04;

    /** UTIL1211 第 3 步：从现在开吃，window tick 内实际到手的（身上没有金苹果为 0）：吃完那一刻的吸收 + 剩下的 tick 里再生回的血（不超过缺的、不超过这口的总再生）；吃不完为 0 */
    public static double windowGain(Snapshot s, double window) {
        double left = window - EAT_TICKS;
        if (left < 0 || !s.inv.has(ItemIds.HEAL_ENCHANTED) && !plain(s)) return 0;
        boolean plain = plain(s);
        double regen = plain ? APPLE_REGEN : ENCHANTED_REGEN, absorb = plain ? APPLE_ABSORB : ENCHANTED_ABSORB;
        return Math.min(Math.max(0, s.self.maxHp - s.self.hp), Math.min(regen, left * REGEN_RATE)) + Math.max(0, absorb - s.self.absorption);
    }

    // SPAR10
    public static double mealValue(Snapshot s, double window) {
        double now = windowGain(s, window);
        if (window < EAT_TICKS || s.target() == null || !s.target().knownMace) return now;
        double later = Math.max(0, healGain(s) - now);
        return now + later * window / (window + later / REGEN_RATE);
    }

    /** replay_fix_1121 B1：这一口回血划算 */
    public static boolean healPays(Snapshot s) {
        return healUtility(s) > 0;
    }
}
