package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.PerfNoTrack;
import com.google.common.collect.Table;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.world.waypoints.WaypointTransmitter;

/**
 * perf_1106 P3b：本 mod 的兵（PerfNoTrack.ourSoldier，身份判据，实体存在的第一 tick 就成立）既不当定位栏接收者，也不当来源
 *（作者 11-06 夜：真人定位栏任何时候都不显示兵）。
 * 接收者 = players 成员 + trackers 里以它为行的条目；来源 = waypoints 成员 + trackers 里以它为列的条目。
 * 来源移动时 onUpdate 遍历全部接收者，接收者移动时 updatePlayerPos 遍历全部来源，兵两边都占就是 O(兵²)。
 * 建 tracker 只经两个私有 refreshTracking 重载，调用方 onTrack / onUpdate / addPlayer / updatePlayerPos / 公开的 refreshTracking(来源)
 *（ServerScoreboard 入队、离队、队伍改设置、删队时调，11-07 作者复现：重新认领图腾后兵进新首领的队，真人定位栏出现兵）。
 * 公开入口对兵直接返回，万一已登记（开关运行中被改过、旧版本漏网）顺手移出：来源走 onUntrack（给真人发 untrack 包），接收者不发包（假连接没有客户端）。
 * 两个私有重载再兜一层：以后多出来的调用方也建不出兵的 tracker（代价：真人 / 别人的假人之间每次刷新多两次身份判断）。
 * 登记入口：接收者只有 addPlayer（进世界、接收距离属性变化）；来源只有 onTrack（进世界 / 重生 / 换维度、addPlayer 末尾、传输距离属性变化、/waypoint 改配置），两处对兵都不登记。
 */
@Mixin(ServerWaypointManager.class)
public abstract class ServerWaypointHandlerMixin {
    @Shadow @Final private Set<WaypointTransmitter> waypoints;
    @Shadow @Final private Set<ServerPlayer> players;
    @Shadow @Final private Table<ServerPlayer, WaypointTransmitter, WaypointTransmitter.Connection> connections;

    @Shadow
    public abstract void untrackWaypoint(WaypointTransmitter waypoint);

    @Shadow
    public abstract void trackWaypoint(WaypointTransmitter waypoint);

    /** 原版 addPlayer：进 players、对每个来源建 tracker，末尾 hasWaypoint 时 onTrack(自己)。兵只保留最后一步（来源开关另管） */
    @Inject(method = "addPlayer", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noWaypointReceiverJoin(ServerPlayer player, CallbackInfo ci) {
        if (!PerfNoTrack.skipWaypointReceiver(player)) return;
        if (player.isTransmittingWaypoint()) trackWaypoint(player);
        ci.cancel();
    }

    @Inject(method = "updatePlayer", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noWaypointReceiver(ServerPlayer player, CallbackInfo ci) {
        if (!PerfNoTrack.skipWaypointReceiver(player)) return;
        players.remove(player);
        connections.row(player).clear();
        ci.cancel();
    }

    @Inject(method = "trackWaypoint(Lnet/minecraft/world/waypoints/WaypointTransmitter;)V", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noWaypointSourceTrack(WaypointTransmitter waypoint, CallbackInfo ci) {
        if (PerfNoTrack.skipWaypointSource(waypoint)) ci.cancel();
    }

    @Inject(method = "updateWaypoint(Lnet/minecraft/world/waypoints/WaypointTransmitter;)V", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noWaypointSourceUpdate(WaypointTransmitter waypoint, CallbackInfo ci) {
        if (!PerfNoTrack.skipWaypointSource(waypoint)) return;
        // 每次 setPos 都到这里：只查 O(1) 的 waypoints；不在 waypoints 里的残留 tracker 由真人 updatePlayerPos 走到下面三参重载时清掉
        if (waypoints.contains(waypoint)) untrackWaypoint(waypoint);
        ci.cancel();
    }

    /** 原版：对 players 每人 refreshTracking(接收者, 来源)，不进 waypoints；建出来的 tracker 之后由真人的 updatePlayerPos 一直更新 */
    @Inject(method = "remakeConnections(Lnet/minecraft/world/waypoints/WaypointTransmitter;)V", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noWaypointSourceRefresh(WaypointTransmitter waypoint, CallbackInfo ci) {
        if (!PerfNoTrack.skipWaypointSource(waypoint)) return;
        // 原版 onUntrack：列里每个 tracker untrack（真人客户端去掉点）、清列、移出 waypoints。containsColumn 走全部行，这条入口只在队伍变动时调
        if (waypoints.contains(waypoint) || connections.containsColumn(waypoint)) untrackWaypoint(waypoint);
        ci.cancel();
    }

    /** 建 tracker 的重载：兵在任一端都不建 */
    @Inject(method = "createConnection(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/waypoints/WaypointTransmitter;)V",
            at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noSoldierTrackerCreate(ServerPlayer receiver, WaypointTransmitter waypoint, CallbackInfo ci) {
        if (PerfNoTrack.skipWaypointSource(waypoint) || PerfNoTrack.skipWaypointReceiver(receiver)) ci.cancel();
    }

    /** 更新 / 重建已有 tracker 的重载（调用方遍历的是复制出来的集合，这里删表项安全）：兵的 tracker 删掉，来源是兵时给接收者发 untrack */
    @Inject(method = "updateConnection(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/waypoints/WaypointTransmitter;Lnet/minecraft/world/waypoints/WaypointTransmitter$Connection;)V",
            at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noSoldierTrackerRefresh(ServerPlayer receiver, WaypointTransmitter waypoint, WaypointTransmitter.Connection tracker,
                                                      CallbackInfo ci) {
        boolean source = PerfNoTrack.skipWaypointSource(waypoint);
        if (!source && !PerfNoTrack.skipWaypointReceiver(receiver)) return;
        connections.remove(receiver, waypoint);
        if (source) tracker.disconnect();
        ci.cancel();
    }
}
