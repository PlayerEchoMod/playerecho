package io.github.noncontextual.playerecho.unit;

public final class StealthArrival {
    private StealthArrival() {}

    public static final double FRONT_DISTANCE = 16;

    public static boolean near(double x, double y, double z, double tx, double ty, double tz) {
        double dx = x - tx, dz = z - tz;
        return dx * dx + dz * dz <= 9 && Math.abs(y - ty) <= 1.25;
    }

}
