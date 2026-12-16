package io.github.noncontextual.playerecho.brain.skill.ranged;

/** replay_fix_1121 §C；coding_loop W2-5 */
public final class LoadedHop {
    private LoadedHop() {}

    /** W2-5 */
    public static double chance(double rate, double tierScale) {
        return Math.max(0, Math.min(1, rate * tierScale));
    }

    /** W2-5 ③ */
    public static int late(int airTicks, int ticksToFire) {
        return Math.max(0, airTicks - ticksToFire);
    }

    /** W2-5 ②③ */
    public static double weighed(double chance, int late, double lateOk) {
        if (late <= 0) return chance;
        return lateOk <= 0 ? 0 : chance * Math.exp(-late / lateOk);
    }

    /** W2-5 */
    public static boolean hop(boolean charged, boolean using, boolean ground, boolean fluid, double chance, double u) {
        return charged && !using && ground && !fluid && u < chance;
    }
}
