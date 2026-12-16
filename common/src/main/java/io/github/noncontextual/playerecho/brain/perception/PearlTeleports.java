package io.github.noncontextual.playerecho.brain.perception;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 珍珠把扔的人传送过去的累计次数（design/fall_rescue.md §3）：EnderPearlEntityMixin 在原版传送成功、调 onLanding 的那一刻记一次，快照照抄进 Snapshot.Self.pearlTeleports。
 * 玩家自己知道"我被自己的珍珠传过去了"；Descend 等珍珠时比扔的那一 tick 的计数多了就是送到了，不再按位移猜（快过 2 格 / tick 的下落每 tick 都像传送）。
 * 每名玩家一个 int，下线不清（UUID 不复用、数量 = 见过的玩家数）
 */
public final class PearlTeleports {
    private static final Map<UUID, Integer> COUNT = new ConcurrentHashMap<>();

    private PearlTeleports() {}

    public static void landed(UUID player) {
        COUNT.merge(player, 1, Integer::sum);
    }

    public static int count(UUID player) {
        return COUNT.getOrDefault(player, 0);
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        COUNT.clear();
    }
}
