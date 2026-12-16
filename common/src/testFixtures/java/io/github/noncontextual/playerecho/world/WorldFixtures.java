package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

public final class WorldFixtures {
    private WorldFixtures() {}

    public static List<String> bumped(JsonObject root, String uuid, Map<String, Integer> current, String mod) {
        JsonObject s = root.get(JoinNoticeStore.KEY) instanceof JsonObject o ? o : new JsonObject();
        JsonObject p = s.get(JoinNoticeStore.SEEN) instanceof JsonObject seen && seen.get(uuid) instanceof JsonObject q && q.get(JoinNoticeStore.KITS) instanceof JsonObject k ? k : null;
        if (p == null) return JoinNoticeStore.bumpedIn(root, current, mod);
        List<String> out = new ArrayList<>();
        for (var e : current.entrySet()) {
            int before = JsonReq.integerOr(p, e.getKey(), -1);
            if (before >= 0 && e.getValue() > before) out.add(e.getKey());
        }
        return out;
    }

    public static boolean has(ServerLevel world, BlockPos pos) {
        var chunks = MapSupplies.TABLE.get(world.dimension()); if (chunks == null) return false;
        var set = chunks.get(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        return set != null && set.contains(pos.asLong());
    }

    public static List<String> shareable() {
        return SaveSchema.WORLD.stream().filter(k -> k.share() != SaveSchema.Share.WORLD).map(SaveSchema.Key::name).toList();
    }

    public static java.util.Collection<SkinBundle.LocalSkin> overrides(SkinBundle subject) {
        return subject.overrides.values();
    }

    public static synchronized boolean settled(MinecraftServer server) {
        return SpokeNight.pending == null && SpokeNight.enabled(server) == SpokeNight.active;
    }
}
