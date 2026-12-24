package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.ManagedProfile;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.BiConsumer;

/** entry_routes_1223 */
public final class EntryScene {
    private static final IdentityHashMap<Object, List<ServerPlayer>> active = new IdentityHashMap<>();
    private static BiConsumer<ServerPlayer, Boolean> send = (player, on) -> {};
    private EntryScene() {}

    public static void sender(BiConsumer<ServerPlayer, Boolean> sender) { send = sender; }

    public static void begin(Object key, ServerLevel world, Vec3 center, FactionDefs.EntryRide ride) {
        if (!(ride instanceof FactionDefs.BurstRide burst)) return;
        if (burst.style() == FactionDefs.BurstStyle.RIPTIDE && world == world.getServer().overworld()
                && !world.getLevelData().isRaining()) world.setWeatherParameters(0, 6000, true, false);
        if (burst.style() != FactionDefs.BurstStyle.MIST || active.containsKey(key)) return;
        var viewers = world.players().stream().filter(p -> !ManagedProfile.marked(p.getGameProfile())
                && p.distanceToSqr(center) <= 96 * 96 && !p.hasDisconnected()).toList();
        active.put(key, viewers);
        for (var p : viewers) send.accept(p, true);
    }

    public static void end(Object key) {
        var viewers = active.remove(key);
        if (viewers == null) return;
        for (var p : viewers)
            if (!p.hasDisconnected() && active.values().stream().noneMatch(list -> list.contains(p))) send.accept(p, false);
    }

    public static void runtimeStopped() { active.clear(); }
}
