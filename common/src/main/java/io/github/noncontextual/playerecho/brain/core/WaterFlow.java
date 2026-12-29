package io.github.noncontextual.playerecho.brain.core;

/** WATER1226 */
public final class WaterFlow {
    private WaterFlow() {}

    public static int updates(Vec3 source, Vec3 cell, boolean falls) {
        int down = (int) (Math.floor(source.y()) - Math.floor(cell.y()));
        int across = (int) (Math.abs(Math.floor(source.x()) - Math.floor(cell.x()))
                + Math.abs(Math.floor(source.z()) - Math.floor(cell.z())));
        if (down < 0 || across > 1 || down > 1) return -1;
        if (across == 0) return down;
        if (down > 0) return -1;
        return falls ? 2 : 1;
    }

    public static int through(int first, int layers) {
        return first < 0 ? -1 : first + layers - 1;
    }

    public static Vec3 cell(Vec3 at) {
        return new Vec3(Math.floor(at.x()), Math.floor(at.y()), Math.floor(at.z()));
    }

    public static Vec3 centre(Vec3 cell) {
        return new Vec3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }
}
