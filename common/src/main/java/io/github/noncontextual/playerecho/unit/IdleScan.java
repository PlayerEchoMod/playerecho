package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.perception.LosCache;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * 待机感知的一次扫描（docs/design/snapshot_on_demand.md S2 / S3），每兵一份，只活在同一 tick 的同一次建快照里。
 * <ul>
 * <li>S2（-Dplayerecho.snapIdleSort，默认开）：近处自己人按距离排序时距离只算一遍（改前比较器每次比较都重算两次），按下标稳定排序，
 *     次序与改前 List.sort(comparingDouble(distanceTo)) 逐个相同；准星一兵一次（IdleFacts.idleViewFor）。</li>
 * <li>S3（-Dplayerecho.snapMateNear，默认开）：host.mateNear 与待机扫描用同一个玩家索引查询、同一个 mate 判据、同一个距离与视线判据，
 *     只是按索引次序找第一个。照索引次序重放：待机扫描已经问过视线的用当时的结果（同 tick 再问 LosCache 只会命中同一条缓存或同样被预算推迟，
 *     没有副作用），没问过的照旧问 LosCache——问视线的次序、次数与改前完全相同。</li>
 * </ul>
 */
public final class IdleScan {
    static final boolean SORT = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.snapIdleSort"));
    static final boolean MATE_NEAR = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.snapMateNear"));

    private ServerPlayer p;
    private long tick = Long.MIN_VALUE;
    private List<Player> near;
    private double[] dist = new double[16];
    /** 0 = 待机扫描没问这一个的视线，1 = 看得见，2 = 看不见 */
    private byte[] los = new byte[16];

    void clear() {
        p = null;
        near = null;
    }

    double[] dist(int n) {
        if (dist.length < n) dist = new double[Math.max(n, dist.length * 2)];
        if (los.length < n) los = new byte[Math.max(n, los.length * 2)];
        java.util.Arrays.fill(los, 0, n, (byte) 0);
        return dist;
    }

    void done(ServerPlayer p, List<Player> near, long tick) {
        this.p = p;
        this.near = near;
        this.tick = tick;
    }

    void los(int idx, boolean see) {
        los[idx] = see ? (byte) 1 : (byte) 2;
    }

    boolean valid(ServerPlayer p, long tick) {
        return near != null && this.p == p && this.tick == tick;
    }

    /** 改前 mateNear 的判据按索引次序重放（near 里的都已过 mate 判据） */
    boolean mateNear(ServerPlayer p, int ttl) {
        for (int i = 0; i < near.size(); i++) {
            Player e = near.get(i);
            double d = SORT ? dist[i] : p.distanceTo(e);
            if (d > 8) continue;
            boolean see = los[i] != 0 ? los[i] == 1 : LosCache.canSee(p, e, ttl, false);
            if (see) return true;
        }
        return false;
    }

    /**
     * 由近到远的下标次序。sort = true：dist 先填好，按下标插入排序（稳定，比较用 Double.compare，与 comparingDouble 同口径）；
     * false：改前的写法（比较器里现算 distanceTo），dist 不填
     */
    static int[] order(ServerPlayer p, List<Player> near, double[] dist, boolean sort) {
        int n = near.size();
        int[] order = new int[n];
        if (!sort) {
            Integer[] boxed = new Integer[n];
            for (int i = 0; i < n; i++) boxed[i] = i;
            java.util.Arrays.sort(boxed, java.util.Comparator.comparingDouble(i -> p.distanceTo(near.get(i))));
            for (int i = 0; i < n; i++) order[i] = boxed[i];
            return order;
        }
        for (int i = 0; i < n; i++) dist[i] = p.distanceTo(near.get(i));
        return stableOrder(dist, n, order);
    }

    /** 按 key 升序的稳定下标排序（插入排序；n 是 8.5 格内的自己人数，几十个） */
    public static int[] stableOrder(double[] key, int n, int[] order) {
        for (int i = 0; i < n; i++) {
            int j = i;
            while (j > 0 && Double.compare(key[order[j - 1]], key[i]) > 0) {
                order[j] = order[j - 1];
                j--;
            }
            order[j] = i;
        }
        return order;
    }
}
