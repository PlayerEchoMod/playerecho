package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.data.HabitCentre;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/** TOTEMWINDOW1228 */
public final class TotemDemand {
    private TotemDemand() {}

    static boolean wants(Snapshot s, float fall, int lead, HabitView habit) {
        float hp = s.self.hp + s.self.absorption;
        boolean off = ItemIds.TOTEM.equals(s.inv.offhand);
        double price = price(habit, off);
        double smash = NeedValue.smashDuring(s, NeedValue.H);
        boolean land = fall > 0 && s.descend.probed && s.descend.landTicks >= 0;
        if (land && smash > 0) land = fall >= hp && smash >= hp ? s.descend.landTicks <= s.smashDue - s.tick : fall >= smash;
        boolean eating = !off && s.self.activeConsumable;
        double cover = off || land || smash <= 0 ? 0 : s.smashChance * s.smashCovered * (NeedValue.loss(s, smash) - NeedValue.loss(s, 0));
        if (land || smash > 0) {
            if (dated(s, land, land ? fall : smash, lead, off, hp, cover + price)) return true;
            // 手上这口已经和那一下比过；旁边的人照样打得死的，不因为先有这一下就不管
            if (eating) return false;
            fall = 0;
        }
        // 吃到一半可以吃完再换：现在换只多护住剩下这几 tick，要赔掉这一口
        double window = eating ? Math.min(NeedValue.H, s.self.useLeft) : NeedValue.H;
        double saved = Math.max(window / NeedValue.H * OffhandHome.totem(s, 0, 0),
                DefenceHands.saved(s, NeedValue.death(Math.max(fall, eating ? NeedValue.during(s, window) : NeedValue.incoming(s)), hp), hp));
        if (!(saved > price)) return false;
        double keep = cover + (off ? 0 : Math.max(NeedValue.readyHit(s), apple(s) ? HealingFood.windowGain(s, NeedValue.H) : 0));
        if (off ? s.inv.has(ItemIds.SHIELD) : ItemIds.SHIELD.equals(s.inv.offhand)) keep += Math.max(0, OffhandHome.shield(s));
        return saved > keep + price;
    }

    private static boolean dated(Snapshot s, boolean land, double damage, int lead, boolean off, double hp, double price) {
        long eta = land ? s.descend.landTicks : s.smashDue - s.tick;
        double chance = land ? 1 : s.smashChance;
        double risk = NeedValue.death(damage, hp);
        double saved = off || lead <= eta ? chance * DefenceHands.saved(s, risk, hp) : 0;
        return saved > price + (off ? 0 : Math.max(NeedValue.readyHit(s), finish(s, eta, damage, hp, risk, chance)));
    }

    /** 副手离开常放的那件要付的；已经换上的少付一个近似平手带，免得在带边上来回换 */
    private static double price(HabitView habit, boolean off) {
        var table = NeedLayer.Table.get();
        if (off) return table.prefCost();
        double centre = new HabitCentre(habit).required("offhand.totemAt");
        return table.prefCost() + table.tieBand() + WeightedChoice.prefCost(habit.num("offhand.totemAt", centre), centre, table.prefCost());
    }

    private static double finish(Snapshot s, long eta, double damage, double hp, double risk, double chance) {
        if (!apple(s) || s.self.useLeft >= eta) return 0;
        double gain = HealingFood.windowGain(s, eta);
        return gain + chance * NeedValue.DEATH * (risk - NeedValue.death(damage, hp + gain));
    }

    private static boolean apple(Snapshot s) {
        return s.self.activeConsumable
                && (ItemIds.GOLDEN_APPLE.equals(s.self.activeItem) || ItemIds.ENCHANTED_APPLE.equals(s.self.activeItem));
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
}
