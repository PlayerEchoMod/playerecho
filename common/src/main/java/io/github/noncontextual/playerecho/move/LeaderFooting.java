package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * 首领站稳的脚高（TODO 4zbg，作者 11-11 夜「首领最好着地/不动 5s 后再进行 y 轴运算（不动主要是考虑到创造模式）」；取代 11-05 版）：
 * 不会飞的兵按这个高度做竖直的事（垫高、阶梯、往下挖、首领那格当墙），水平照实时位置跟。
 * 站稳 = 着地（含骑着着地的载具），或位置在每轴 STILL_TOL 格内连续 STILL_TICKS tick 没动（创造悬停、梯子上、水里停住都靠这条）。
 * 没站稳时上下两个方向都用最后站稳的高度；从没站稳过用实时高度。按首领 UUID 一份，换维度 / 换实体（死亡重生、重新登录）清掉重记。
 * 只在有兵来问时更新（同一 tick 多次问结果相同）。
 */
public final class LeaderFooting {
    public static final int STILL_TICKS = 100;
    static final double STILL_TOL = 0.3;
    /**
     * N6（docs/design/nav_backoff.md §9）的滞后：刚变成没站稳的头 GRACE tick 仍算站稳（按最后站稳的高度）。首领跳一下（腾空 &lt; 15 tick、落回 ±1 格）
     * 不会让兵丢掉正在执行的爬升路
     */
    public static final int GRACE = 20;
    private static final Map<UUID, Track> LAST = new HashMap<>();

    private LeaderFooting() {}

    public static double footY(Player leader, long now) {
        Entity v = leader.getVehicle();
        boolean grounded = leader.onGround() || v != null && v.onGround();
        String world = WorldScope.id(leader);
        return LAST.computeIfAbsent(leader.getUUID(), u -> new Track())
                .y(now, leader.getId(), world, leader.getX(), leader.getY(), leader.getZ(), grounded);
    }

    /** 这名首领现在算不算站稳（N6；同一 tick 先调过 footY 才是这一 tick 的值）：从没站稳过 = 没站稳 */
    public static boolean settled(Player leader, long now) {
        Track t = LAST.get(leader.getUUID());
        return t != null && t.settled(now);
    }

    /**
     * 跟随的兵用的首领高度（纯函数，BotUnit.leaderAt 唯一调用）：此刻在飞（滑翔中 / FollowLift 飞行）照实时；首领站稳照站稳高度；
     * 没站稳（N6）取首领 x / z 下面的地面 groundY，比兵的脚 feetY 高出 1 格以上就按兵的脚高。带不带滑翔物不进来——只看在没在飞（11-12 改判）
     */
    public static double followY(boolean inFlight, double liveY, double settledY, boolean settled, double groundY, double feetY) {
        if (inFlight) return liveY;
        if (settled) return settledY;
        return groundY > feetY + 1 ? feetY : groundY;
    }

    public static void clear() { LAST.clear(); }

    /** 一名首领的站稳记录（纯数据，单元测试直接驱动） */
    public static final class Track {
        private int entity = Integer.MIN_VALUE;
        private String world;
        private double settledY = Double.NaN;
        private double sx, sy, sz;
        private long since = Long.MIN_VALUE;
        /** 最近一次从站稳变成没站稳的 tick；站稳时为 Long.MIN_VALUE */
        private long unsettledAt = Long.MIN_VALUE;

        /** 这一 tick 竖直上用的高度 */
        public double y(long now, int entityId, String worldKey, double x, double y, double z, boolean grounded) {
            if (entityId != entity || !worldKey.equals(world)) {
                entity = entityId;
                world = worldKey;
                settledY = Double.NaN;
                since = Long.MIN_VALUE;
                unsettledAt = Long.MIN_VALUE;
            }
            if (since == Long.MIN_VALUE || Math.abs(x - sx) > STILL_TOL || Math.abs(y - sy) > STILL_TOL || Math.abs(z - sz) > STILL_TOL) {
                sx = x;
                sy = y;
                sz = z;
                since = now;
            }
            if (grounded || now - since >= STILL_TICKS) {
                settledY = y;
                unsettledAt = Long.MIN_VALUE;
            } else if (unsettledAt == Long.MIN_VALUE) unsettledAt = now;
            return Double.isNaN(settledY) ? y : settledY;
        }

        /** 现在算站稳：着地 / 不动满 STILL_TICKS，或刚没站稳不到 GRACE tick；从没站稳过不算 */
        public boolean settled(long now) {
            return !Double.isNaN(settledY) && (unsettledAt == Long.MIN_VALUE || now - unsettledAt < GRACE);
        }
    }
}
