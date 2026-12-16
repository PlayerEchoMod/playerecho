package io.github.noncontextual.playerecho.world;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.util.UUID;

public final class EntityLookup {
    private EntityLookup() {}

    /** 各维度里按 UUID 找实体；没有返回 null */
    public static Entity find(MinecraftServer server, UUID id) {
        if (id == null) return null;
        for (ServerLevel w : server.getAllLevels()) {
            Entity e = w.getEntity(id);
            if (e != null) return e;
        }
        return null;
    }
}
