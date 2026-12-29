package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import java.util.function.ToIntFunction;

/**
 * 打法的选择声明（v3_contracts §1.4 / §1.6）：偏好 = 每兵习惯 style.&lt;name&gt;（defaults.json），只在值相差不到一个平手带时起作用；
 * 熟练度 = 现有档键（0 不进候选）。值多少由各打法的 value 报，这里不看局面
 */
public record StyleDecl(String name, ToIntFunction<HabitView> tierOf) {
    /** 击退流：档 = 挥手档（地面近战的关键原子，Proficiency groundMelee），下限 1——什么都没有时总能挥手 */
    public static final StyleDecl KNOCK = new StyleDecl("knock", StyleDecl::meleeTier);
    /** 暴击流：档同击退流 */
    public static final StyleDecl CRIT = new StyleDecl("crit", StyleDecl::meleeTier);
    /** 游击：近战的原子 + 阵型给的接近点与后撤窗口；档同近战（阵型是命令参数，不是偏好：可行性看阵型） */
    public static final StyleDecl SKIRMISH = new StyleDecl("skirmish", StyleDecl::meleeTier);
    /** 弓：档 = tier.bowShot（缺省 3，同 BowShot.params） */
    public static final StyleDecl BOW = new StyleDecl("bow", h -> (int) TierLerp.x(h, "bowShot", 3, 3));
    /** 弩和弓在同一远程层，档位各读自己的基本功。旧档缺键取 3。 */
    public static final StyleDecl CROSSBOW = new StyleDecl("crossbow", h -> (int) TierLerp.x(h, "crossbowVolley", 3, 3));
    /** 锤：档 = 组内最好一项（空战组看 tier.maceSmash，地面组看挥手档、下限 1；组内各项仍由 EngageSlot 按选项档过滤） */
    public static final StyleDecl MACE = new StyleDecl("mace", h -> Math.max(MaceKit.tier(h, "maceSmash"), meleeTier(h)));
    /** 等高空龙：够不着时的站位，恒 3 */
    public static final StyleDecl DRAGON_WAIT = new StyleDecl("dragonWait", h -> 3);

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

    static int meleeTier(HabitView h) {
        return Math.max(1, Proficiency.tier(h, "swing"));
    }
}
