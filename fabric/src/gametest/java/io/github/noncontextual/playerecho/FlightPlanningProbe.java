package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/** Counts solver calls from the native decision path while a fixture watches its own Bot. */
public final class FlightPlanningProbe {
    record Sample(int tick, BlockPos cell, Vec3 result) {}
    private record Watch(String method, List<Sample> samples) {}
    private static final WeakHashMap<ServerPlayer, Watch> watches = new WeakHashMap<>();

    static List<Sample> begin(ServerPlayer player, String method) {
        var samples = new ArrayList<Sample>();
        watches.put(player, new Watch(method, samples));
        return samples;
    }

    public static void observe(ServerPlayer player, String method, Vec3 result) {
        var watch = watches.get(player);
        if (watch != null && watch.method.equals(method))
            watch.samples.add(new Sample(player.level().getServer().getTickCount(), player.blockPosition(), result));
    }

    static void end(ServerPlayer player) { watches.remove(player); }
}
