package io.github.noncontextual.playerecho.world;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * 原版 ServerChunkLoadingManager.isAnyNonSpectatorWithin(pos, r) 的同结果快路（作者 11-17「岩浆判定卡死」）。
 * 原版：岩浆每次随机刻（LavaFluid.onRandomTick → ServerWorld.canFireSpread，规则 fire_spread_radius_around_player 默认 128）把这个维度的全部玩家
 * 挨个比 3D 距离，第一名 &lt; r 就真；兵也是玩家。被兵加载、会随机刻、却离所有人都超过 r 的区块（11-17 实测待命平台周围约四成），每格岩浆每次都把全部
 * 玩家看完才得出「假」：约 105 名在线时服务端 243 ms / tick、线程转储一半样本在这里。
 * 这里：①「假」的证明按区块列缓存——每名玩家（含旁观者）记一个锚点位置，D = 这一列到所有锚点的最近水平距离，S = 此刻离自己锚点最远的那名走了多远；
 * D − S − MARGIN &gt; r 时这一列里任何一格离任何玩家的 3D 距离都 &gt; r，答「假」。S 超过 EPOCH、有人进出时全部重取锚点、清空缓存（原地晃动不累加）；
 * ②「真」记下那名玩家，下次先看他。其余照原版全扫一遍（同时顺手算 D）。结果与原版逐次相同；MARGIN 兜同一 tick 里随机刻之后的位移
 *（原版先随机刻、后实体 tick，玩家在随机刻那段不动）。
 */
public final class FireSpreadNear<P> {
    /** 玩家的位置与旁观状态 */
    public interface View<P> { double x(P p); double y(P p); double z(P p); boolean spectator(P p); }

    /** 同一 tick 里随机刻之后的位移余量（格） */
    static final double MARGIN = 8;
    /** 有人离锚点超过这么远就重取锚点（格） */
    static final double EPOCH = 32;
    /** 缓存条数上限，超过就清（区块列数，下界一大片也就几千） */
    static final int CAP = 1 << 16;

    private final View<P> view;
    private final Map<P, double[]> last = new IdentityHashMap<>();
    /** 玩家 → 锚点 */
    private final Long2DoubleOpenHashMap far = new Long2DoubleOpenHashMap();
    private final Long2ObjectOpenHashMap<P> witness = new Long2ObjectOpenHashMap<>();
    private long tick = Long.MIN_VALUE;
    private double moved;
    /** 统计：快路答「假」/ 见证答「真」/ 全扫 */
    public long fastFalse, fastTrue, full;

    public FireSpreadNear(View<P> view) { this.view = view; far.defaultReturnValue(Double.NaN); }

    public boolean anyWithin(Collection<P> players, int bx, int by, int bz, int r, long now) {
        if (now != tick) refresh(players, now);
        long key = io.github.noncontextual.playerecho.brain.core.CellKey.column(bx >> 4, bz >> 4);
        double k = far.get(key);
        if (!Double.isNaN(k) && k - moved - MARGIN > r) { fastFalse++; return false; }
        P w = witness.get(key);
        if (w != null && last.containsKey(w) && within(w, bx, by, bz, r)) { fastTrue++; return true; }
        full++;
        int x0 = bx & ~15, z0 = bz & ~15;
        double d = Double.POSITIVE_INFINITY;
        for (P p : players) {
            if (within(p, bx, by, bz, r)) { witness.put(key, p); far.remove(key); return true; }
            double[] a = last.get(p);
            double dx = Math.max(0, Math.max(x0 - a[0], a[0] - (x0 + 15))), dz = Math.max(0, Math.max(z0 - a[2], a[2] - (z0 + 15)));
            d = Math.min(d, Math.hypot(dx, dz));
        }
        if (far.size() >= CAP) { far.clear(); witness.clear(); }
        far.put(key, d);
        witness.remove(key);
        return false;
    }

    /** 原版 isNonSpectatorWithinDistance：Vec3d(BlockPos)（格的角）到玩家位置的 3D 距离 &lt; r */
    private boolean within(P p, int bx, int by, int bz, int r) {
        if (view.spectator(p)) return false;
        double dx = view.x(p) - bx, dy = view.y(p) - by, dz = view.z(p) - bz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz) < r;
    }

    private void refresh(Collection<P> players, long now) {
        tick = now;
        double most = 0;
        boolean reset = last.size() != players.size();
        for (P p : players) {
            double[] q = last.get(p);
            if (q == null) { reset = true; break; }
            most = Math.max(most, Math.hypot(view.x(p) - q[0], view.z(p) - q[2]));
        }
        if (reset || most > EPOCH) {
            last.clear();
            for (P p : players) last.put(p, new double[]{view.x(p), view.y(p), view.z(p)});
            far.clear(); witness.clear(); moved = 0;
            return;
        }
        moved = most;
    }
}
