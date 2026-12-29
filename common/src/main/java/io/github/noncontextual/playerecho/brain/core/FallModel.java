package io.github.noncontextual.playerecho.brain.core;

/**
 * 一名兵此刻的摔落伤害模型（docs/NAVIGATION.md §3.4，1.21.11 字节码核对）：
 * 原始伤害 = floor((下落距离 × 落点距离系数 + 1e-6 − safe_fall_distance) × 落点倍率 × fall_damage_multiplier)（LivingEntity.computeFallDamage）；
 * 摔落在 #bypasses_armor 里，护甲值、韧性不减；抗性提升 × max(25 − 5(等级 + 1), 0) / 25；保护类附魔点数（保护、摔落保护，封顶 20）× (1 − 点数 / 25)
 * （LivingEntity.modifyAppliedDamage → DamageUtil.getInflictedDamage）。两个属性取兵身上的实际值（含装备的属性修饰），附魔点数取实际装备。
 *
 * @param safe       safe_fall_distance 属性
 * @param mult       fall_damage_multiplier 属性
 * @param protection 对摔落伤害源的附魔保护点数（未封顶）
 * @param resistance 抗性提升等级 + 1（没有为 0）
 */
public record FallModel(double safe, double mult, double protection, int resistance) {
    /** 没穿甲、没药水的玩家 */
    public static final FallModel BARE = new FallModel(Ballistics.SAFE_FALL, 1, 0, 0);

    /** 落点修正：干草块 / 蜂蜜块倍率 0.2、黏液块 0（不潜行）、床把下落距离减半、水 / 蛛网 / 细雪清零（Block.onLandedUpon 各实现） */
    public record Landing(double distanceFactor, double multiplier) {
        public static final Landing NORMAL = new Landing(1, 1), NONE = new Landing(1, 0), HAY = new Landing(1, 0.2f);
    }

    /**
     * 落地那一下接得住人的东西，宿主照原版读（方块 McBlockGrid.cushion，手上的物品 DescendProbe.cushions）：landing 怎么减摔伤；
     * sticks 粘住人；bounces 把人弹起来；back 用完收得回来；thrown 往下扔出去的，不是放在落点上
     */
    public record Cushion(Landing landing, boolean sticks, boolean bounces, boolean back, boolean thrown) {
        public static final Cushion WATER = new Cushion(Landing.NONE, false, false, true, false), BLAST = new Cushion(Landing.NONE, false, false, false, true);

        public Cushion(Landing landing, boolean sticks, boolean bounces) {
            this(landing, sticks, bounces, false, false);
        }
    }

    /** 下落 distance 格落在 landing 上受到的伤害（已减免，未取整：原版减免后不再取整） */
    public double damage(double distance, Landing landing) {
        int raw = (int) Math.floor((distance * landing.distanceFactor() + 1e-6 - safe) * landing.multiplier() * mult);
        if (raw <= 0) return 0;
        double d = raw;
        if (resistance > 0) d = d * Math.max(25 - resistance * 5, 0) / 25.0;
        return Ballistics.protect(d, protection);
    }

    public double damage(double distance) {
        return damage(distance, Landing.NORMAL);
    }

    /** 普通落点上伤害 < budget 的最大整格下落（上限 cap）；budget ≤ 0 时只有无伤的距离 */
    public int maxDistance(double budget, int cap) {
        int k = 0;
        while (k < cap && (damage(k + 1) < budget || damage(k + 1) == 0)) k++;
        return k;
    }

    /**
     * 直接跳下的规则（NAVIGATION.md §3.4）：平时伤害 < frac × 当前血量（不算吸收，偏保守）；紧急时落地后血量 ≥ hpAfter（副手是图腾时 hpAfterTotem），
     * 任何时候伤害按公式不致死
     */
    public record JumpRule(double frac, double hpAfter, double hpAfterTotem) {
        public double budget(double health, boolean emergency, boolean totem) {
            if (!emergency) return frac * health;
            double keep = totem ? hpAfterTotem : hpAfter;
            return Math.min(health - keep + 1e-9, health);
        }

        public boolean allowed(double damage, double health, boolean emergency, boolean totem) {
            if (damage >= health) return false;
            if (damage == 0) return true;
            return emergency ? health - damage >= (totem ? hpAfterTotem : hpAfter) : damage < frac * health;
        }
    }
}
