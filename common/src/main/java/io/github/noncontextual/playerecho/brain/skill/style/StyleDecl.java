package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.SituationTags;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import java.util.function.LongToDoubleFunction;
import java.util.function.ToIntFunction;

/**
 * 打法的选择声明（v3_contracts §1.4 / §1.6，brain_v3_target §2.5；作者 11-05 晚裁定③：偏好 × 熟练度 × 情境修正，每次按情境重选、承诺锁防抖）。
 * 偏好 = 每兵习惯 style.&lt;name&gt;（defaults.json，现为固定 1、不抽签）；熟练度 = 现有档键（0 不进候选）；情境修正 = 按标签名查的乘子。
 * 各打法实现只转发这里（同一事实一处）；CandidateSets 读这里。改前的先后（弓 → 弩 → 等龙 → 近战族）由兜底层保住（FightSlot），乘子只在同一层里分比例。
 * S2c §2.7
 */
public record StyleDecl(String name, ToIntFunction<HabitView> tierOf, LongToDoubleFunction weightOf) {
    /*
     * 标签按名查（SituationTags 的表下标；M2 合并后改查 Situations.id，只改 bit()）。查不到的标签（targetBlocking 待 M2 情境表加）= 不修正
     */
    static final int IN_REACH = bit("targetInReach"), NEAR = bit("enemyNear"), AIRBORNE = bit("airborne"), BLOCKING = bit("targetBlocking"),
            LOW_HEALTH = bit("lowHealth"), HP_BAND = bit("hpBand"), ATTACKING = bit("targetAttacking");

    /** 击退流 / 暴击流的局面偏向（作者 11-06 傍晚 tagWeight 两条）：偏向的局面里权重乘这么多（AI 助手定的倍数，只改两者之间的抽签比例） */
    static final double LEAN = 2;

    /**
     * 击退流（裁决 1，由原 MeleeStyle 拆）：档 = 挥手档（地面近战的关键原子，Proficiency groundMelee），下限 1——什么都没有时总能挥手。
     * 自己血少（lowHealth / hpBand）× LEAN（作者：血少 / 想控距偏击退）
     */
    public static final StyleDecl KNOCK = new StyleDecl("knock", StyleDecl::meleeTier, t -> melee(t) * (lowHp(t) ? LEAN : 1));
    /**
     * 暴击流（裁决 1）：档同击退流。贴脸（目标在触及内）∧ 对手在进攻（targetAttacking：目标 20 tick 内打中过我）∧ 自己不残血 × LEAN
     * （作者：对手贴脸对砍、自己血多偏暴击）
     */
    public static final StyleDecl CRIT = new StyleDecl("crit", StyleDecl::meleeTier,
            t -> melee(t) * (has(t, IN_REACH) && has(t, ATTACKING) && !lowHp(t) ? LEAN : 1));
    /** 游击：近战的原子 + 阵型给的接近点与后撤窗口；档同近战（阵型是命令参数，不是偏好：可行性看阵型） */
    public static final StyleDecl SKIRMISH = new StyleDecl("skirmish", StyleDecl::meleeTier, StyleDecl::melee);
    /** 弓：档 = tier.bowShot（缺省 3，同 BowShot.params）；近处有人 / 举盾 / 在空中归 AttackUtility.bowDamage（UTIL1211） */
    public static final StyleDecl BOW = new StyleDecl("bow", h -> (int) TierLerp.x(h, "bowShot", 3, 3), t -> 1);
    /** 弩和弓在同一远程层，档位各读自己的基本功。旧档缺键取 3。 */
    public static final StyleDecl CROSSBOW = new StyleDecl("crossbow", h -> (int) TierLerp.x(h, "crossbowVolley", 3, 3), t -> 1);
    /** 锤：档 = 组内最好一项（空战组看 tier.maceSmash，地面组看挥手档、下限 1；组内各项仍由 EngageSlot 按选项档过滤）；在空中归 engageDamage（UTIL1211） */
    public static final StyleDecl MACE = new StyleDecl("mace", h -> Math.max(MaceKit.tier(h, "maceSmash"), meleeTier(h)), t -> 1);
    /** 追（CART1211）：档恒 3，不按情境修正；价值全在 AttackUtility.chaseDamage */
    public static final StyleDecl CHASE = new StyleDecl("chase", h -> 3, t -> 1);
    /** 等高空龙：够不着时的站位，恒 3；能射时先射（现行：弓先、将军的弩先），乘子小于远程的最小值 */
    public static final StyleDecl DRAGON_WAIT = new StyleDecl("dragonWait", h -> 3, t -> 0.1);

    /** 偏好键 */
    public String prefKey() {
        return "style." + name;
    }

    /** 偏好：每兵习惯 style.&lt;name&gt;；没有习惯视图 / 没有这一项为 1，负数按 0 */
    public double preference(HabitView h) {
        return h == null ? 1 : Math.max(0, h.num(prefKey(), 1));
    }

    /** 熟练度 0..3；没有习惯视图按 3（最好的一版） */
    public int tier(HabitView h) {
        return h == null ? 3 : Math.max(0, Math.min(3, tierOf.applyAsInt(h)));
    }

    public double tagWeight(long tags) {
        return weightOf.applyAsDouble(tags);
    }

    static int meleeTier(HabitView h) {
        return Math.max(1, Proficiency.tier(h, "swing"));
    }

    /** 近战族的基础乘子：距离与逼近时间已统一由 AttackUtility 量化，标签层只保留血量 / 对砍倾向（docs/design/unified_attack_utility_1209.md） */
    static double melee(long tags) {
        return 1;
    }

    static boolean lowHp(long tags) {
        return has(tags, LOW_HEALTH) || has(tags, HP_BAND);
    }

    static int bit(String id) {
        return SituationTags.index(id);
    }

    static boolean has(long tags, int bit) {
        return bit >= 0 && (tags & 1L << bit) != 0;
    }
}
