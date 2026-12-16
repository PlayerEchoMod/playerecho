package io.github.noncontextual.playerecho.gtmixin;

import com.google.common.collect.Table;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 只在 GameTest：AC-NULL-LOCATOR-2 读定位栏 tracker 表（接收者 × 来源） */
@Mixin(ServerWaypointManager.class)
public interface WaypointTrackersAccessor {
    @Accessor("connections") Table<ServerPlayer, WaypointTransmitter, WaypointTransmitter.Connection> fakesoldiers$trackers();
}
