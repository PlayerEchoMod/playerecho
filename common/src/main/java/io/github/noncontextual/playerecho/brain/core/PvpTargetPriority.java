package io.github.noncontextual.playerecho.brain.core;

public final class PvpTargetPriority {
    public static final double FOCUS_RANGE = 8.0;
    private static final int HIT_BONUS_TICKS = 40;

    private PvpTargetPriority() {}

    public static double score(double distance, boolean melee, double recentHit, int alliesOnTarget) {
        double availability = switch (alliesOnTarget) {
            case 0 -> 1.0;
            case 1 -> 0.65;
            case 2 -> 0.50;
            default -> 0.40;
        };
        double approach = Math.max(0.0, 24.0 - 2.0 * distance);
        return approach * availability + (melee ? 6.0 : 0.0) + recentHit;
    }

    public static double hitBonus(long age) {
        if (age < 0 || age >= HIT_BONUS_TICKS) return 0.0;
        return 8.0 * Math.min(1.0, (HIT_BONUS_TICKS - age) / 30.0);
    }
}
