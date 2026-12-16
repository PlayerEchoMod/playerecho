package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.platform.Hooks;

import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

/**
 * perf_1106 P1：受控 NULL 兵不当实体追踪的观察者（-Dplayerecho.perfNoTrack，默认开）。兵仍是被追踪的实体（真人照常看见兵）；
 * 兵自己不进任何 EntityTracker 的 listeners（EntityTrackerMixin），区块管理里它的位置更新只处理它自己那一条追踪器（ServerChunkLoadingManagerMixin）。
 * 前提：兵的感知全部直接读服务端世界（MobIndex / PlayerIndex / getEntitiesByClass / 射线），不读发给兵的包、不读追踪集合。
 * P3b：本 mod 的兵既不当定位栏（locator bar）的接收者（-Dplayerecho.perfNoWaypointRx），也不当来源（-Dplayerecho.perfNoWaypointTx，作者 11-06 夜：
 * 真人定位栏任何时候都不显示兵），两个开关都默认开，ServerWaypointHandlerMixin。判据是身份（ourSoldier），不是 BotInput 接管：出兵第一 tick、待命兵都算。
 * tick_profile.md F1 / F2：别的假人（不是本 mod 的兵、也不是真人：地图用命令方块驱动的 Carpet 假人等）同样没有客户端，
 * F1（-Dplayerecho.perfNoTrackFakes，默认关：law215 实测只省 0.1 ms）不当实体追踪的观察者，F2（-Dplayerecho.perfNoWaypointRxFakes，默认开：law215 省约 10 ms / tick）
 * 不当定位栏接收者（仍是来源：真人照常在定位栏上看见它们）。
 * GameTest 里假人常当真人的替身（观察者、定位栏接收者），build.gradle 给 GameTest 关掉这两个开关
 */
public final class PerfNoTrack {
    public static boolean on = enabled(SwitchRegistry.property("playerecho.perfNoTrack"));
    public static boolean noWaypointRx = enabled(SwitchRegistry.property("playerecho.perfNoWaypointRx"));
    public static boolean noWaypointTx = enabled(SwitchRegistry.property("playerecho.perfNoWaypointTx"));
    public static boolean noTrackFakes = Boolean.getBoolean("playerecho.perfNoTrackFakes");
    static boolean noWaypointRxFakes = enabled(SwitchRegistry.property("playerecho.perfNoWaypointRxFakes"));

    private PerfNoTrack() {}

    /** ServerChunkLoadingManagerMixin：p 不挂玩家区块票（待命兵，Staging.noChunkTickets） */
    public static boolean noChunkTickets(ServerPlayer p) {
        return Staging.noChunkTickets(p);
    }

    public static boolean enabled(String property) {
        return !"false".equalsIgnoreCase(property);
    }

    /** 不当观察者：开关开着，且是本 mod 输入层 2 tick 内接管过的假人（BotInput.active：真人、地图 bot、待命没接管的假人都不算） */
    public static boolean skip(ServerPlayer p) {
        return on && BotInput.active(p) != null || noTrackFakes && otherFake(p);
    }

    /**
     * tick_profile.md §15 B：players 去掉「不当观察者、且一定不在任何未退役追踪器的 listeners 里」的玩家（EntityTrackerMixin.noViewer 对它们是空操作），
     * 次序不变；没有可去的原样返回同一个列表
     */
    public static java.util.List<ServerPlayer> observers(java.util.List<ServerPlayer> players) {
        int n = players.size(), i = 0;
        while (i < n && !silent(players.get(i))) i++;
        if (ListenerCount.broken) Hooks.observation.trackerBroken();
        if (i == n) return players;
        java.util.ArrayList<ServerPlayer> out = new java.util.ArrayList<>(n - 1);
        for (int j = 0; j < i; j++) out.add(players.get(j));
        for (int j = i + 1; j < n; j++) {
            ServerPlayer q = players.get(j);
            if (!silent(q)) out.add(q);
        }
        Hooks.observation.trackerFiltered(n - out.size());
        return out;
    }

    /** updateTrackedStatus(q) 对任何未退役的追踪器都是空操作（noViewer 取消且不 stopTracking） */
    private static boolean silent(ServerPlayer q) {
        return skip(q) && ListenerCount.noop(q.connection, false);
    }

    /** P3b 不当定位栏接收者 */
    public static boolean skipWaypointReceiver(ServerPlayer p) {
        return noWaypointRx && ourSoldier(p) || noWaypointRxFakes && otherFake(p);
    }

    /** F1 / F2：没有客户端的别的假人（真人永远是 ServerPlayerEntity 本身；本 mod 的兵另有上面的判据） */
    static boolean otherFake(ServerPlayer p) {
        return p != null && p.getClass() != ServerPlayer.class && !NullIds.ours(p.getUUID());
    }

    /** P3b 不当定位栏来源；来源不是玩家（原版只有 LivingEntity）的一律不管 */
    public static boolean skipWaypointSource(Object source) {
        return noWaypointTx && source instanceof ServerPlayer p && ourSoldier(p);
    }

    /** 本 mod 的兵：实体一存在就成立（onTrack / addPlayer 在进世界时调用，那时 BotInput 还没接管） */
    public static boolean ourSoldier(ServerPlayer p) {
        return soldierIdentity(p.getClass() != ServerPlayer.class, p.getUUID());
    }

    /**
     * fakeBody：Carpet 假人（ServerPlayerEntity 子类；真人永远是 ServerPlayerEntity 本身，同 BotInput.active），所以真人永远不算。
     * UUID：NULL 兵 / 指挥官 / PvpBench 人物 / EndTrial 首领是 "NULL" 前缀，Wraith 是 "WRTH"；人物 _slicee / _________、独立重锤手、数据包 Soldier_n
     * 用离线 UUID，由 BotProfiles.precache 登记（NullIds.ours）。别人出的假人（地图 bot、VexBot）不算
     */
    public static boolean soldierIdentity(boolean fakeBody, UUID id) {
        return fakeBody && NullIds.ours(id);
    }
}
