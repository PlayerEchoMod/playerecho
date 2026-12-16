package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;

/** One observed-health rule for TotemSwap (hotbar F swap, or a pack totem fetched straight into the offhand, hotbar_v2 §2); no inventory or input effects. */
public final class TotemDemand {
    private TotemDemand() {}

    public static boolean wants(float vitality, float maxHit, boolean offhandTotem, ProfParams params, HabitView habit) {
        float floor = (float) (habit == null ? required(params, "lethalFloor")
                : habit.num("offhand.totemAt", required(params, "lethalFloor")));
        float lethal = Math.max(floor, maxHit);
        return vitality <= lethal || offhandTotem && vitality < Math.max((float) required(params, "safeFloor"),
                lethal + (float) required(params, "safeMargin"));
    }

    /**
     * 正在往下掉、现在着地会掉多少血（作者 11-14「小兵搭路摔下去都不换图腾」；录像 15_22_21：78 次 ≥ 30 格的坠落，开始掉和落地前一刻图腾在手上的 0 次，
     * 摔死 12 名）。兵自己感知得到：已经掉了多高。原版摔落伤害 = 掉落高度 − 3（不算护甲、摔落保护，偏保守 = 换得早一点）。
     * 不在空中、在滑翔 / 水里 / 梯子上 / 载具里为 0。当成「马上要挨的一下」并进换图腾的判断（TotemSwap）
     */
    public static float fallHit(boolean onGround, boolean gliding, boolean inWater, boolean climbing, boolean vehicle, double fallDistance) {
        if (onGround || gliding || inWater || climbing || vehicle || fallDistance <= 3) return 0;
        return (float) (fallDistance - 3);
    }

    private static double required(ProfParams params, String key) {
        double value = params.num(key, Double.NaN);
        if (Double.isNaN(value)) throw new IllegalStateException("totemSwap: missing param " + key);
        return value;
    }
}
