package io.github.noncontextual.playerecho.brain.skill.ranged;

/** Choose a real weapon task from observed charge/ammunition and the existing shot window. */
public enum CrossbowPlan {
    AMMO, RELOAD, SHOT, MELEE;

    /**
     * 对着举起的盾（0.9.3 F1，{@link ShieldHold}）：CLEAR 照常；HOLD = 已上弦、盾正对着举着、还在等（站住瞄着不发，调用方不按发射）；
     * AWAY = 盾正对着举着且没上弦（不开始上弦），或已上弦拿满 shieldHold（改近战，弩保持上弦）
     */
    public enum Shield { CLEAR, HOLD, AWAY }

    /** W2-5 ④ */
    public static final int NEVER = Integer.MAX_VALUE;

    public static boolean changeAngle(boolean charged, boolean visible, double distance, double shootWithin, int holdFire, Shield shield) {
        return charged && visible && distance <= shootWithin && holdFire > 0 && shield != Shield.AWAY;
    }

    /** W2-5 ④ */
    public static int ticksToFire(boolean visible, double distance, double shootWithin, int cooldown, int holdFire, Shield shield) {
        return visible && distance <= shootWithin && shield == Shield.CLEAR ? Math.max(0, Math.max(cooldown, holdFire)) : NEVER;
    }

    public static CrossbowPlan choose(boolean charged, boolean loading, boolean loadable, boolean prepareAmmo,
                                      boolean visible, double distance, double shootWithin, int cooldown, int holdFire) {
        return choose(charged, loading, loadable, prepareAmmo, visible, distance, shootWithin, cooldown, holdFire, Shield.CLEAR);
    }

    public static CrossbowPlan choose(boolean charged, boolean loading, boolean loadable, boolean prepareAmmo,
                                      boolean visible, double distance, double shootWithin, int cooldown, int holdFire, Shield shield) {
        if (charged) return shield != Shield.AWAY && visible && distance <= shootWithin && cooldown == 0 && holdFire == 0 ? SHOT : MELEE;
        if (loading) return RELOAD;
        if (prepareAmmo) return AMMO;
        return loadable && shield == Shield.CLEAR ? RELOAD : MELEE;
    }
}
