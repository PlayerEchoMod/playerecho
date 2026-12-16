package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 起跳的可达包络（docs/design/ledge_guard.md §3）：一次起跳从离地到落回的身体中心轨迹，每一点外扩 margin 格，扫到的列里有没有悬崖列
 * （{@link EdgeSupport#dropColumn}，与输入层其余边缘判定同一张表：走进去往下超过 maxFall 才有可站处、落点不是水）。
 * margin = 实测的横向偏差（录像 15_22_21 落回同高的屋顶疾跑跳 n = 1680：落点偏起跳方向 p90 单人 0.75、1 格内 1 名自己人 1.04、≥ 2 名 1.17，
 * 含空中自己修方向与被挤），所以"轨迹外扩 margin 内没有悬崖列"= 这一跳在九成的偏差下都落在有支撑的地方。
 * 纯函数：只经 BlockGrid 读格子；同一次调用里每列只判一次
 */
public final class LedgeEnvelope {
    /** 没扫到悬崖列 */
    public static final long NONE = Long.MIN_VALUE;

    private LedgeEnvelope() {}

    /**
     * 轨迹点 (xs[i], zs[i])，i &lt; n（身体中心，含起跳点与落点）：任一点到某个悬崖列的格正方形的水平距离 ≤ margin，返回那一列（{@link #pack}），否则 NONE。
     * y = 起跳时脚所在的格高（落差按起跳面算）
     */
    public static long hit(BlockGrid g, int y, double[] xs, double[] zs, int n, double margin, int maxFall, int maxFallWater) {
        long[] seen = new long[64];
        boolean[] drop = new boolean[64];
        int used = 0;
        for (int i = 0; i < n; i++) {
            double px = xs[i], pz = zs[i];
            int x0 = floor(px - margin), x1 = floor(px + margin), z0 = floor(pz - margin), z1 = floor(pz + margin);
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    double dx = px < x ? x - px : px > x + 1 ? px - x - 1 : 0, dz = pz < z ? z - pz : pz > z + 1 ? pz - z - 1 : 0;
                    if (dx * dx + dz * dz > margin * margin) continue;
                    long key = pack(x, z);
                    int at = -1;
                    for (int k = 0; k < used; k++) if (seen[k] == key) { at = k; break; }
                    boolean d;
                    if (at >= 0) d = drop[at];
                    else {
                        d = EdgeSupport.dropColumn(g, x, y, z, maxFall, maxFallWater);
                        if (used == seen.length) {
                            seen = java.util.Arrays.copyOf(seen, used * 2);
                            drop = java.util.Arrays.copyOf(drop, used * 2);
                        }
                        seen[used] = key;
                        drop[used++] = d;
                    }
                    if (d) return key;
                }
            }
        }
        return NONE;
    }

    /** 身体中心 (x, z) 到 r 格内最近的悬崖列（格正方形）的水平距离；r 内没有返回 +∞。中心已在悬崖列上方 = 0 */
    public static double nearest(BlockGrid g, double x, int y, double z, double r, int maxFall, int maxFallWater) {
        double best = Double.POSITIVE_INFINITY;
        int x0 = floor(x - r), x1 = floor(x + r), z0 = floor(z - r), z1 = floor(z + r);
        for (int bx = x0; bx <= x1; bx++) {
            for (int bz = z0; bz <= z1; bz++) {
                double dx = x < bx ? bx - x : x > bx + 1 ? x - bx - 1 : 0, dz = z < bz ? bz - z : z > bz + 1 ? z - bz - 1 : 0;
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > r || d >= best) continue;
                if (EdgeSupport.dropColumn(g, bx, y, bz, maxFall, maxFallWater)) best = d;
            }
        }
        return best;
    }

    public static long pack(int x, int z) {
        return io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z);
    }

    public static int unpackX(long k) {
        return (int) (k >> 32);
    }

    public static int unpackZ(long k) {
        return (int) k;
    }

    static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }
}
