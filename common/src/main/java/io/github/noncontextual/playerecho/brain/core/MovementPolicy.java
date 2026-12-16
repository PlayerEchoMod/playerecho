package io.github.noncontextual.playerecho.brain.core;

/**
 * 移动方式与距离偏好的唯一事实源（docs/design/movement_and_distance_policy_1209.md，C4）：纯值类型 + 纯函数，不依赖技能实现包。
 * 各打法 / 拉开做法的距离魔数只从这里读；改距离带先改设计稿的映射表。
 */
public final class MovementPolicy {
    private MovementPolicy() {}

    /**
     * 一条距离偏好带：min ≤ ideal ≤ max（格）。{@link #fit} 在 ideal 处为 1，向两端用 smoothstep 平滑降到 0，带外为 0（两端连续，无断崖）；
     * min = 0 表示没有下限（贴脸不扣分），ideal 以内恒为 1
     */
    public record DistanceBand(double min, double ideal, double max) {
        public DistanceBand {
            if (!(min >= 0 && min <= ideal && ideal <= max)) throw new IllegalArgumentException("band needs 0 <= min <= ideal <= max: " + min + "/" + ideal + "/" + max);
        }

        public boolean contains(double d) {
            return d >= min && d <= max;
        }

        public boolean tooClose(double d) {
            return d < min;
        }

        public boolean tooFar(double d) {
            return d > max;
        }

        public double fit(double d) {
            if (Double.isNaN(d) || d > max || d < min) return 0;
            if (d <= ideal) return min <= 0 || ideal <= min ? 1 : smooth((d - min) / (ideal - min));
            return max <= ideal ? 1 : smooth((max - d) / (max - ideal));
        }

        private static double smooth(double x) {
            x = Math.max(0, Math.min(1, x));
            return x * x * (3 - 2 * x);
        }
    }

    /**
     * 战斗脱离 / 拉开的移动方式家族（与 control/route/MeansKind 的 WALK / PEARL / WIND_PEARL / ELYTRA 同名对齐；RIPTIDE / WEB / KNOCKBACK 为战斗侧独有）。
     * clearsCrowd：瞬移 / 起飞类，一次就能甩开同速疾跑的围攻；consumesItem：每用一次消耗道具（珍珠、风弹、烟花、蛛网）
     */
    public enum DisengageMode {
        WALK(false, false), PEARL(true, true), WIND_PEARL(true, true), ELYTRA(true, true), RIPTIDE(true, false), WEB(false, true), KNOCKBACK(false, false);

        private final boolean clearsCrowd, consumesItem;

        DisengageMode(boolean clearsCrowd, boolean consumesItem) {
            this.clearsCrowd = clearsCrowd;
            this.consumesItem = consumesItem;
        }

        public boolean clearsCrowd() {
            return clearsCrowd;
        }

        public boolean consumesItem() {
            return consumesItem;
        }
    }

    /** 各角色 / 意图的标准距离带（格） */
    public enum CombatRole {
        /** 近战触及与地面切入边界 */
        MELEE(new DistanceBand(0.0, 2.8, 3.5)),
        /** 出车安全下界到 setupRange */
        TNT_CART(new DistanceBand(3.0, 5.0, 9.0)), // CART1211
        /** 弓舒适区 */
        BOW(new DistanceBand(8.0, 24.0, 32.0)), // CART1211
        /** 弩舒适区 */
        CROSSBOW(new DistanceBand(6.0, 12.0, 26.0)),
        /** 重锤 / 空战拉升甜点区 */
        MACE_AIR(new DistanceBand(3.0, 10.0, 22.0)),
        /** 回血「拉开再吃」 */
        HEAL_DISENGAGE(new DistanceBand(6.0, 10.0, 16.0)),
        /** 补给「拉开再开盒」：min = 补给安全距离 */
        SUPPLY_DISENGAGE(new DistanceBand(10.0, 14.0, 20.0));

        public final DistanceBand band;

        CombatRole(DistanceBand band) {
            this.band = band;
        }
    }

    /** 移动的四层：贴身节拍 / 接近 / 拉开 / 赶路（非交战） */
    public enum Layer { MICRO, APPROACH, DISENGAGE, TRAVEL }

    /**
     * 全量移动方式登记表（设计稿 §2.3）。role = 服务的距离带；DISENGAGE 层按需要（HEAL / SUPPLY）取带、TRAVEL 层不绑带，这两层为 null。
     * clearsCrowd、consumesItem 语义同 {@link DisengageMode}；DISENGAGE 层逐项取自对应的 DisengageMode
     */
    public enum MoveMethod {
        W_TAP(Layer.MICRO, CombatRole.MELEE, false, false),
        S_TAP(Layer.MICRO, CombatRole.MELEE, false, false),
        KEEP_RANGE(Layer.MICRO, CombatRole.MELEE, false, false),
        STRAFE(Layer.MICRO, CombatRole.MELEE, false, false),
        /** 举盾跳劈：起跳压近距离外不举盾疾跑压近，进距离举盾、举着盾起跳，最高点附近松盾，下落段不疾跑出手，出手后立刻再举盾（CritTiming 的 shieldJump 分支） */
        SHIELD_JUMP_CRIT(Layer.MICRO, CombatRole.MELEE, false, false),
        /** 弓蓄力间隙的后撤跳（{@link #bowKiteHop}） */
        BOW_KITE(Layer.MICRO, CombatRole.BOW, false, false),
        /** 弩装填完等待发射时的跳（LoadedHop） */
        XBOW_HOP(Layer.MICRO, CombatRole.CROSSBOW, false, false),

        SPRINT_CHASE(Layer.APPROACH, CombatRole.MELEE, false, false),
        WIND_JUMP(Layer.APPROACH, CombatRole.MACE_AIR, false, true),
        PEARL_ENGAGE(Layer.APPROACH, CombatRole.MACE_AIR, true, true),
        ELYTRA_DIVE(Layer.APPROACH, CombatRole.MACE_AIR, true, true),
        RIPTIDE_ENGAGE(Layer.APPROACH, CombatRole.MACE_AIR, true, false),
        SPEAR_LUNGE(Layer.APPROACH, CombatRole.MELEE, false, false),

        WALK_RETREAT(DisengageMode.WALK),
        PEARL_DISENGAGE(DisengageMode.PEARL),
        WIND_PEARL_DISENGAGE(DisengageMode.WIND_PEARL),
        ELYTRA_DISENGAGE(DisengageMode.ELYTRA),
        RIPTIDE_DISENGAGE(DisengageMode.RIPTIDE),
        WEB_DISENGAGE(DisengageMode.WEB),
        KNOCKBACK_DISENGAGE(DisengageMode.KNOCKBACK),

        TRAVEL_WALK(Layer.TRAVEL, null, false, false),
        TRAVEL_PEARL(Layer.TRAVEL, null, true, true),
        TRAVEL_WIND(Layer.TRAVEL, null, false, true),
        TRAVEL_ELYTRA(Layer.TRAVEL, null, true, true),
        TRAVEL_BRIDGE(Layer.TRAVEL, null, false, true),
        TRAVEL_BUCKET(Layer.TRAVEL, null, false, false);

        private final Layer layer;
        private final CombatRole role;
        private final DisengageMode disengage;
        private final boolean clearsCrowd, consumesItem;

        MoveMethod(Layer layer, CombatRole role, boolean clearsCrowd, boolean consumesItem) {
            this.layer = layer;
            this.role = role;
            this.disengage = null;
            this.clearsCrowd = clearsCrowd;
            this.consumesItem = consumesItem;
        }

        MoveMethod(DisengageMode mode) {
            this.layer = Layer.DISENGAGE;
            this.role = null;
            this.disengage = mode;
            this.clearsCrowd = mode.clearsCrowd();
            this.consumesItem = mode.consumesItem();
        }

        public Layer layer() {
            return layer;
        }

        /** 服务的距离带；DISENGAGE / TRAVEL 层为 null */
        public CombatRole role() {
            return role;
        }

        /** DISENGAGE 层对应的拉开家族；其余层为 null */
        public DisengageMode disengageMode() {
            return disengage;
        }

        public boolean clearsCrowd() {
            return clearsCrowd;
        }

        public boolean consumesItem() {
            return consumesItem;
        }
    }

    /** 逼近速度超过它（格 / tick）才算在逼近：BowShot 的后撤门与风筝跳共用 */
    public static final double CLOSING_MIN = 0.05;

    /** 弓的舒适距离：切近战线 + 卡边距等待距离；预测拉满出手时目标会进到这以内就后撤 */
    public static double bowComfort(double meleeWithin, double waitDistance) {
        return meleeWithin + waitDistance;
    }

    /**
     * 拉弓时按不按跳（BOW_KITE，设计稿 §4）。水中恒跳（不沉底）。陆地上：原版用物品时移动输入 ×0.2，正在蓄力的 tick 起跳只会晃弹道、拉不开距离；
     * 没在用弓（蓄力开始前的那一 tick / 松弦间隙）且着地，敌人逼近（closingSpeed &gt; {@link #CLOSING_MIN}）到弓舒适带下界内
     * （dist &lt; max(meleeWithin, BOW.min)）才跳：起跳时的后撤水平速度在空中按 0.91 衰减而不是地面 0.546，接下来的蓄力 tick 里还保留着。
     * 敌人在舒适带外或没在逼近都不跳
     */
    public static boolean bowKiteHop(double dist, double closingSpeed, double meleeWithin, boolean usingItem, boolean onGround, boolean inWater) {
        if (inWater) return true;
        if (usingItem || !onGround) return false;
        return dist < Math.max(meleeWithin, CombatRole.BOW.band.min()) && closingSpeed > CLOSING_MIN;
    }

    public static DistanceBand band(CombatRole role) {
        return role.band;
    }

    /** 补给的安全距离：此距离内有看得见的敌人 / 当前目标就不开盒（ShulkerRestock.SAFE_RANGE 同源） */
    public static double supplySafeRange() {
        return CombatRole.SUPPLY_DISENGAGE.band.min();
    }

    /** 水下追击/射击时的上浮判据：目标潜到脚下深水区（targetY < selfY - 0.8）时放开空格允许下潜，其余上浮不沉水 */
    public static boolean waterFloat(boolean inWater, double selfY, double targetY) {
        return inWater && (Double.isNaN(targetY) || targetY >= selfY - 0.8);
    }

    /** 地面近战的距离上限：目标在此距离内按地面近战打，否则追 */
    public static double meleeGroundMax() {
        return CombatRole.MELEE.band.max();
    }
}
