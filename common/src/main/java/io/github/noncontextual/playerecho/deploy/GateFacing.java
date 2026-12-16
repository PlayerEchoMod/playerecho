package io.github.noncontextual.playerecho.deploy;

/** Face locates the frame outside the stand; soldiers emerge in the opposite direction. */
public final class GateFacing {
    private GateFacing() {}

    public static int inward(int dx, int dz, int centerFace) {
        if (dx == 0 && dz == 0) return centerFace;
        if (Math.abs((long) dx) >= Math.abs((long) dz)) return dx > 0 ? 2 : 4;
        return dz > 0 ? 3 : 1;
    }

    /** 原版 yaw（0 = +Z，90 = −X）取最近的正方向，返回 {dx, dz} */
    public static int[] front(float yaw) {
        double r = Math.toRadians(yaw);
        double fx = -Math.sin(r), fz = Math.cos(r);
        return Math.abs(fx) >= Math.abs(fz) ? new int[]{fx > 0 ? 1 : -1, 0} : new int[]{0, fz > 0 ? 1 : -1};
    }
}
