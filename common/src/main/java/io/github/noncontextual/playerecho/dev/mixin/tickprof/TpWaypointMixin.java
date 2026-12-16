package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 整 tick 画像 §2.3：定位栏（locator bar）的位置更新——每个会动的来源对全部接收者、每个会动的玩家对全部来源各走一遍（玩家数的平方）。
 * 跨层列，落在移动实体的 tick 里；本 mod 的兵在 ServerWaypointHandlerMixin 的 HEAD 就被取消，那些调用不记
 */
@Mixin(ServerWaypointManager.class)
public abstract class TpWaypointMixin {
    @Inject(method = {"updateWaypoint(Lnet/minecraft/world/waypoints/WaypointTransmitter;)V"}, at = @At("HEAD"))
    private void playerecho$sourceBegin(WaypointTransmitter waypoint, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.WAYPOINT);
    }

    @Inject(method = {"updateWaypoint(Lnet/minecraft/world/waypoints/WaypointTransmitter;)V"}, at = @At("RETURN"))
    private void playerecho$sourceEnd(WaypointTransmitter waypoint, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.WAYPOINT);
    }

    @Inject(method = "updatePlayer", at = @At("HEAD"))
    private void playerecho$receiverBegin(ServerPlayer player, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.WAYPOINT);
    }

    @Inject(method = "updatePlayer", at = @At("RETURN"))
    private void playerecho$receiverEnd(ServerPlayer player, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.WAYPOINT);
    }
}
