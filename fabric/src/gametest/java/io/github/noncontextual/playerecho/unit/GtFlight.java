package io.github.noncontextual.playerecho.unit;

import net.minecraft.server.level.ServerPlayer;

public final class GtFlight {
    private GtFlight() {}

    public static boolean expire(ServerPlayer player) {
        var net = ElytraNet.STATE.get(player.getUUID());
        if (net == null || net.step != ElytraNet.Step.FLY || net.pilot == null) return false;
        net.pilot.expire(player.level().getServer().getTickCount());
        return true;
    }
}
