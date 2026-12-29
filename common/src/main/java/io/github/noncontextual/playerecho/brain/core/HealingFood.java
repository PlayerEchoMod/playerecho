package io.github.noncontextual.playerecho.brain.core;

/**
 * 食物与进食统一效用函数（docs/design/utility_factors_1209.md §二 #1）。
 * 正向：回血增量（再生 + 饱和度带来的自然回血）+ 饱食度增量 + 吸收增量 + 高爆发威胁下的抗性增量；
 * 负向：进食耗时 × 窗口暴露风险 + 物品稀缺消耗价（ItemValue.consumeCost）。
 * 保留 healGain / healUtility / healPays 供 Sustain / AirEscape / GapTechnique 共享，兼容既有单测。
 */
public final class HealingFood {
    private HealingFood() {}

    /** replay_fix_1121 B1：原版一口的回血（再生）与吸收量，普通 / 附魔金苹果 */
    /** replay_fix_1121 B1：普通金苹果基础物品价（生命点） */
    private static final double HEAL_PRICE = 1;
    /** One point of hunger kept for later running and digging, in health points */
    private static final double HUNGER_WORTH = 0.65;
    /** 附魔金抗性 I 在高爆发威胁下的等价收益、吃食暴露风险惩罚系数 */
    private static final double RES_BURST_GAIN = 14.0, OPEN_RISK_PENALTY = 8.0;

    /** What one bite changes in the body (vanilla items; FOOD = cooked beef): regeneration and absorption in health points, hunger, saturation */
    public enum Kind {
        FOOD(0, 0, 8, 12.8), GOLDEN_APPLE(4, 4, 4, 9.6), ENCHANTED_APPLE(16, 16, 4, 9.6);

        final double regen, absorb, hunger, saturation;

        Kind(double regen, double absorb, double hunger, double saturation) {
            this.regen = regen;
            this.absorb = absorb;
            this.hunger = hunger;
            this.saturation = saturation;
        }
    }

    // ROUTELUNGE1228
    public static double rationCost(Snapshot s, double points) {
        return points / (Kind.FOOD.hunger + Kind.FOOD.saturation)
                * ItemValue.consumeCost(ItemIds.FOOD, s.inv.count(ItemIds.FOOD));
    }

    /** 一口最多补得上的血与吸收 */
    public static double points(Kind k) {
        return k.regen + k.absorb;
    }

    /** 身上的金苹果全吃下去最多补得上多少 */
    public static double carried(Snapshot s) {
        return s.inv.count(ItemIds.GOLDEN_APPLE) * points(Kind.GOLDEN_APPLE) + s.inv.count(ItemIds.ENCHANTED_APPLE) * points(Kind.ENCHANTED_APPLE);
    }

    public static String selector(Snapshot s) {
        return s.inv.healSelector == null ? ItemIds.HEAL : s.inv.healSelector;
    }

    public static Kind apple(Snapshot s) {
        if (s.self.activeConsumable) {
            if (ItemIds.GOLDEN_APPLE.equals(s.self.activeItem)) return Kind.GOLDEN_APPLE;
            if (ItemIds.ENCHANTED_APPLE.equals(s.self.activeItem)) return Kind.ENCHANTED_APPLE;
        }
        if (ItemIds.HEAL_ENCHANTED.equals(selector(s))) return Kind.ENCHANTED_APPLE;
        int hotbar = s.inv.slotOf(ItemIds.HEAL);
        if (hotbar >= 0) {
            if (hotbar == s.inv.slotOf(ItemIds.HEAL_ENCHANTED)
                    || hotbar < s.inv.hotbarItems.length && ItemIds.ENCHANTED_APPLE.equals(s.inv.hotbarItems[hotbar]))
                return Kind.ENCHANTED_APPLE;
            return Kind.GOLDEN_APPLE;
        }
        return plain(s) ? Kind.GOLDEN_APPLE : Kind.ENCHANTED_APPLE;
    }

    /** Vanilla FoodData.tick: a full stomach with saturation heals 1 per 10 ticks, 18 or more 1 per 80; each point healed uses 1.5 of saturation, then of hunger */
    private static final double FAST_HEAL = 1.0 / 10, SLOW_HEAL = 1.0 / 80, HEAL_PER_POINT = 2.0 / 3;
    private static final int FULL = 20, HEALS_FROM = 18;

    /** Health the stomach gives back within ticks, starting from this hunger and saturation */
    static double fed(double food, double saturation, double ticks) {
        if (food < HEALS_FROM || ticks <= 0) return 0;
        double quick = food >= FULL ? Math.min(saturation * HEAL_PER_POINT, ticks * FAST_HEAL) : 0;
        double rest = saturation * HEAL_PER_POINT - quick + (food - HEALS_FROM + 1) * HEAL_PER_POINT;
        return quick + Math.min(rest, (ticks - quick / FAST_HEAL) * SLOW_HEAL);
    }

    /**
     * 统一食物效用 U(f)：
     * 正项 = 缺血补回（含自然回血）+ 吸收边际增量 + 饱食边际增量 + 高爆发威胁 × 抗性边际增量
     * 负项 = 使用时间暴露代价（openRisk）+ 物品稀缺消耗价
     */
    public static double foodUtility(Snapshot s, Kind kind, double openRisk) {
        double value = nourishment(s, kind, openRisk);
        return Double.isFinite(value) ? value + restored(s, kind, Double.MAX_VALUE) : value;
    }

    public static double nourishment(Snapshot s, Kind kind, double openRisk) {
        if (s == null || kind == null) return Double.NEGATIVE_INFINITY;
        double missingFood = Math.max(0, 20 - s.self.food);
        double burst = BurstThreat.level(s);
        // 吸收盾在无爆发威胁时边际权重较低，高爆发时满额计入，防止低危局面误选附魔金
        double absWeight = 0.25 + 0.75 * burst;
        boolean hasRes = resisting(s);

        double resGain = 0, cost;
        switch (kind) {
            case FOOD -> {
                if (!s.inv.has(ItemIds.FOOD) || missingFood <= 0) return Double.NEGATIVE_INFINITY;
                cost = ItemValue.consumeCost(ItemIds.FOOD, Math.max(1, s.inv.count(ItemIds.FOOD))) * 0.5
                        + Math.max(0, kind.hunger - missingFood) * HUNGER_WORTH;
            }
            case GOLDEN_APPLE -> {
                if (!plain(s)) return Double.NEGATIVE_INFINITY;
                cost = HEAL_PRICE / Math.max(1, s.inv.count(ItemIds.GOLDEN_APPLE));
            }
            case ENCHANTED_APPLE -> {
                if (!s.inv.has(ItemIds.HEAL_ENCHANTED)) return Double.NEGATIVE_INFINITY;
                // 已有抗性时不重复计抗性收益，自然避免连吃附魔金
                resGain = hasRes ? 0 : burst * RES_BURST_GAIN;
                // 高稀缺保命价（保底 10 + 存量敏感曲线）：库存越少越惜用，堆叠充足时也不至于在低危/逃逸线以上误选附魔金
                cost = 10.0 + 0.6 * ItemValue.consumeCost(ItemIds.ENCHANTED_APPLE, Math.max(1, s.inv.count(ItemIds.ENCHANTED_APPLE)));
            }
            default -> {
                return Double.NEGATIVE_INFINITY;
            }
        }
        double absorbGain = absorptionGain(s, kind) * absWeight;
        double foodGain = Math.min(missingFood, kind.hunger) * HUNGER_WORTH;
        double timePenalty = Math.clamp(openRisk, 0, 1) * OPEN_RISK_PENALTY;
        return absorbGain + foodGain + resGain - timePenalty - cost;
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
        if (!plain(s) && !s.inv.has(ItemIds.HEAL_ENCHANTED)) return Double.NEGATIVE_INFINITY;
        if (apple(s) == Kind.GOLDEN_APPLE) return healGain(s) - HEAL_PRICE / Math.max(1, s.inv.count(ItemIds.GOLDEN_APPLE));
        // 仅剩附魔金苹果时：若已带抗性且吸收充足，走统一效用避免连吃；否则按唯一回血手段放行
        if (buffed(s)) return foodUtility(s, Kind.ENCHANTED_APPLE, 0);
        return healGain(s) - HEAL_PRICE / Math.max(1, s.inv.count(ItemIds.ENCHANTED_APPLE));
    }

    /** 身上有普通金苹果（#heal 也认附魔金苹果，所以只带附魔的时候 has(HEAL) 也为真；C4 HEALONE1212，constraints_audit_1212.md） */
    public static boolean plain(Snapshot s) {
        return s.inv.has(ItemIds.GOLDEN_APPLE) || s.inv.has(ItemIds.HEAL) && (!s.inv.has(ItemIds.HEAL_ENCHANTED)
                || s.inv.slotOf(ItemIds.HEAL) >= 0 && s.inv.slotOf(ItemIds.HEAL) != s.inv.slotOf(ItemIds.HEAL_ENCHANTED)
                || s.inv.packSlots.containsKey(ItemIds.HEAL)
                && !s.inv.packSlots.get(ItemIds.HEAL).equals(s.inv.packSlots.get(ItemIds.HEAL_ENCHANTED)));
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
    public static double absorptionGain(Snapshot s) {
        return absorptionGain(s, apple(s));
    }

    public static double absorptionGain(Snapshot s, Kind k) {
        return Math.max(0, k.absorb - s.self.absorption);
    }

    public static double healGain(Snapshot s) {
        return bite(s, apple(s), Double.MAX_VALUE);
    }

    /** 吃一口的 tick 数（原版 32）；再生 II 每 tick 回的血（每 25 tick 1 点 → 0.04） */
    public static final int EAT_TICKS = 32;
    static final double REGEN_RATE = 0.04;

    // LOOP1226
    public static int remaining(Snapshot s) {
        return remaining(s, selector(s));
    }

    public static int remaining(Snapshot s, String selector) {
        if (s.self.activeConsumable && (s.self.activeItem == null
                || (ItemIds.FOOD.equals(selector) != ItemUse.alwaysEdible(s.self.activeItem))))
            return Math.max(0, s.self.useLeft);
        return EAT_TICKS + (s.inv.slotOf(selector) < 0 && s.inv.packSlots.containsKey(selector) ? s.inv.fetchTicks : 0);
    }

    /** 吃完后 left tick 里，这一口比不吃多回的血：身上已有的再生、肚子里已有的饱和照样会回的那份不算 */
    public static double restored(Snapshot s, Kind k, double left) {
        if (left <= 0) return 0;
        int delay = remaining(s, k == Kind.FOOD ? ItemIds.FOOD : k == Kind.ENCHANTED_APPLE ? ItemIds.HEAL_ENCHANTED : ItemIds.HEAL);
        double on = Math.min(left, k.regen / REGEN_RATE), had = s.buff.regenTicks, rate = s.buff.regenRate;
        double own = Math.min(had, delay + on) * rate, extra = Math.max(0, on * REGEN_RATE - Math.min(on, Math.max(0, had - delay)) * rate);
        if (!Double.isNaN(s.self.saturation)) {
            double food = Math.min(FULL, s.self.food + k.hunger);
            own += fed(s.self.food, s.self.saturation, delay + on);
            extra += Math.max(0, fed(food, Math.min(food, s.self.saturation + k.saturation), left) - fed(s.self.food, s.self.saturation, left));
        }
        return Math.min(Math.max(0, s.self.maxHp - s.self.hp - own), extra);
    }

    /** UTIL1211 第 3 步：从现在开吃，window tick 内实际到手的（身上没有金苹果为 0）：吃完那一刻的吸收 + 剩下的 tick 里再生回的血（不超过缺的、不超过这口的总再生）；吃不完为 0 */
    public static double windowGain(Snapshot s, double window) {
        double left = window - remaining(s);
        if (left < 0 || !s.inv.has(ItemIds.HEAL_ENCHANTED) && !plain(s)) return 0;
        return bite(s, apple(s), left);
    }

    private static double bite(Snapshot s, Kind k, double left) {
        return restored(s, k, left) + absorptionGain(s, k);
    }

    /** 从头吃一口补得上多少，不封顶：缺的血（身上的再生和肚子里的饱和照样会回的不算）加上缺的吸收 */
    public static double missing(Snapshot s, Kind k) {
        double on = k.regen / REGEN_RATE;
        int delay = remaining(s, k == Kind.ENCHANTED_APPLE ? ItemIds.HEAL_ENCHANTED : ItemIds.HEAL);
        double own = Math.min(s.buff.regenTicks, delay + on) * s.buff.regenRate;
        if (!Double.isNaN(s.self.saturation)) own += fed(s.self.food, s.self.saturation, delay + on);
        return Math.max(0, s.self.maxHp - s.self.hp - own) + absorptionGain(s, k);
    }

    /** 一共补 gain 的一口，从头吃起，window 内到手的那份：吃完先有吸收，再慢慢回血 */
    public static double within(Kind k, double gain, double window) {
        double left = window - EAT_TICKS, shield = Math.min(gain, k.absorb);
        return left < 0 ? 0 : shield + Math.min(gain - shield, left * REGEN_RATE);
    }

    /** 这一口在 window 里值多少：窗口里到手的，加上之后慢慢回的（越慢越打折）。不看现在在干什么：打、回血、避险问到的是同一个数 */
    public static double mealValue(Snapshot s, double window) {
        double now = windowGain(s, window);
        if (window < remaining(s)) return now;
        double later = Math.max(0, healGain(s) - now);
        return now + later * window / (window + later / REGEN_RATE);
    }

    /** replay_fix_1121 B1：这一口回血划算 */
    public static boolean healPays(Snapshot s) {
        return healUtility(s) > 0;
    }
}
