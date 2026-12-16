package io.github.noncontextual.playerecho.brain.control;

/**
 * 弩上弦时原版装哪一支（Player.getProjectile → ProjectileWeaponItem.getHeldProjectile，1.21.11）：先看手上——副手、再主手，是箭或烟花就装它；
 * 否则按背包格号 0–35 第一格箭（快捷栏 0–8 在前）。烟花只从手上装。缓降箭射击按它决定直接上弦，还是先在背包里把缓降箭换到前面
 */
public final class CrossbowAmmo {
    public enum Ammo { NONE, ARROW, SLOW_FALL, ROCKET }

    /** 下一支在副手 */
    public static final int OFFHAND = 40;

    /**
     * READY = 下一支就是背包里的缓降箭；MOVE = 背包第 from 格的缓降箭与第 to 格（现在的下一支）互换；
     * HANDS = 手上拿着弹药（副手不放缓降箭，先等手空出来）；NONE = 没有缓降箭
     */
    public enum Load { READY, MOVE, HANDS, NONE }

    public record Plan(Load load, int from, int to) {}

    private CrossbowAmmo() {}

    /** 下一支在哪：OFFHAND、主手 = selected、背包格 0–35；没有为 −1。slots = 背包 36 格（selected 那格就是主手） */
    public static int next(Ammo[] slots, Ammo offhand, int selected) {
        if (offhand != Ammo.NONE) return OFFHAND;
        if (slots[selected] != Ammo.NONE) return selected;
        for (int i = 0; i < slots.length; i++) if (slots[i] == Ammo.ARROW || slots[i] == Ammo.SLOW_FALL) return i;
        return -1;
    }

    /**
     * 副手拿着弹药、又没有图腾 / 盾可换上时，按 F 把它换到快捷栏哪一格：先找空格，再找不是弹药、不是弩的格（换回来的东西进副手也不挡装填）；没有为 −1
     */
    public static int clearTo(Ammo[] slots, boolean[] emptyHotbar, int bow) {
        for (int h = 0; h < 9; h++) if (emptyHotbar[h]) return h;
        for (int h = 0; h < 9; h++) if (h != bow && slots[h] == Ammo.NONE) return h;
        return -1;
    }

    /** selected = 上弦时主手那格（弩） */
    public static Plan slowFall(Ammo[] slots, Ammo offhand, int selected) {
        int sf = java.util.Arrays.asList(slots).indexOf(Ammo.SLOW_FALL);
        if (sf < 0 && offhand != Ammo.SLOW_FALL) return new Plan(Load.NONE, -1, -1);
        int next = next(slots, offhand, selected);
        if (next == OFFHAND || next == selected) return new Plan(Load.HANDS, -1, next);
        return slots[next] == Ammo.SLOW_FALL ? new Plan(Load.READY, next, next) : new Plan(Load.MOVE, sf, next);
    }
}
