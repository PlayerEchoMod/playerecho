package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** 坐着载具入场（阵营文件 deploy.horn 的 ghast / silk）：召唤首领、补兵和吹号角出兵都从这里进 */
public final class EntryRides {
    public record Rider(ServerPlayer player, BotUnit unit, Vec3 ground, float heading) {
        public Rider(ServerPlayer player, BotUnit unit, Vec3 ground) { this(player, unit, ground, Float.NaN); }
    }

    private EntryRides() {}

    public static boolean mountedFire(ServerPlayer player) {
        return GhastFlight.riding(player) && player.getVehicle().getFirstPassenger() != player
                && player.getVehicle().getControllingPassenger() != player;
    }

    public static boolean riding(ServerPlayer player) {
        return GhastFlight.riding(player) || SilkDrop.riding(player);
    }

    /** 坐着己方载具入场时，由驾驶位乘客按原版按键驾驶 */
    public static void drive(ServerPlayer player) {
        GhastFlight.drive(player);
    }

    /** 从待命区送这些人入场，返回到场人数 */
    public static int send(ServerLevel world, Vec3 facing, List<Rider> riders, FactionDefs.EntryRide ride) {
        return switch (ride) {
            case FactionDefs.GhastRide ghast -> GhastFlight.send(world, facing, riders, ghast);
            case FactionDefs.SilkRide silk -> SilkDrop.send(world, facing, riders, silk);
            case FactionDefs.BurstRide burst -> BurstSpawn.send(world, facing, riders, burst);
        };
    }

    static boolean aboard(Rider r, net.minecraft.world.entity.Entity ride) {
        return r.player.isAlive() && !r.player.isRemoved() && r.player.getVehicle() == ride;
    }

    static boolean place(Rider r, Vec3 at, float yaw) {
        return EntryActions.relocate(r.player, (ServerLevel) r.player.level(), at, yaw);
    }

    /** 载具由入场代码逐 tick 摆位，不走实体自己的移动；乘客跟着走 */
    static void move(net.minecraft.world.entity.Entity ride, Vec3 at, float yaw) {
        ride.snapTo(at, yaw, 0);
        for (var passenger : ride.getPassengers()) ride.positionRider(passenger);
    }
}
