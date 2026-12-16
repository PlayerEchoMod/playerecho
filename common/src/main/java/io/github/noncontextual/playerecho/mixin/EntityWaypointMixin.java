package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.mech.ClientMotion;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 定位栏（waypoint）更新：兵的一 tick 里位置要设三次（travel 走一次、ClientMotion 退回 tick 开头、按移动包再走到同一个终点），
 * 每次 setPos 都让 ServerWaypointHandler 对全部玩家重算一遍（玩家数的平方，AC-PERF-2 里占服务端线程约 30%）。
 * 兵在 ClientMotion 的推迟窗口里（begin 到发移动包前）只记下"动过"，窗口结束时按终点更新一次；定位栏只看当前位置，终态与逐次更新相同
 */
@Mixin(Entity.class)
public abstract class EntityWaypointMixin {
    @WrapOperation(method = "setPosRaw(DDD)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/waypoints/ServerWaypointManager;updateWaypoint(Lnet/minecraft/world/waypoints/WaypointTransmitter;)V"))
    private void fakesoldiers$deferWaypoint(ServerWaypointManager handler, WaypointTransmitter waypoint, Operation<Void> original) {
        if (!ClientMotion.deferred((Entity) (Object) this)) original.call(handler, waypoint);
    }

    @WrapOperation(method = "setPosRaw(DDD)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/waypoints/ServerWaypointManager;updatePlayer(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void fakesoldiers$deferPlayerPos(ServerWaypointManager handler, ServerPlayer player, Operation<Void> original) {
        if (!ClientMotion.deferred((Entity) (Object) this)) original.call(handler, player);
    }
}
