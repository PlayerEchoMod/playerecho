package io.github.noncontextual.playerecho.brain.control.nav;

/** BF1127 G2（docs/NAVIGATION.md §5.1 G2；数据在本机 data/20261127_leap_odds） */
public final class LeapOdds {
    private LeapOdds() {}

    public static final double PRIOR = 0.8;

    public static boolean standing = true;

    /** BF1127 G2：[dy + 1][gap − 1][min(runUp, 3)]，NaN = 没测 */
    static final double[][][] P = {
            {{1.000, 1.000, 1.000, 1.000}, {1.000, 1.000, 1.000, 1.000}, {1.000, 1.000, 1.000, 1.000}},
            {{0.992, 1.000, 1.000, 0.995}, {1.000, 1.000, 1.000, 1.000}, {0.996, 1.000, 0.996, 1.000}},
            {{0.996, 0.979, 0.987, 0.978}, {1.000, 0.996, 1.000, 1.000}, {Double.NaN, Double.NaN, Double.NaN, Double.NaN}},
    };

    public static double p(int dy, int gap, int runUp) {
        double v = P[dy + 1][gap - 1][Math.min(runUp, 3)];
        return Double.isNaN(v) ? PRIOR : v;
    }

    public static boolean live(int gap, int runUp) {
        return standing || runUp >= gap - 1;
    }
}
