package io.github.noncontextual.playerecho.platform;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Hooks.BE_UNLOAD / ENTITY_UNLOAD 除 mixin 注入点外的两条来源，同 fabric-lifecycle-events LifecycleEventsImpl（neoforge_port_p3_multiloader §3.2）：
 * 区块卸载时这个区块的方块实体；关服逐个关世界时，已加载区块的方块实体与世界里全部实体。服务端线程
 */
public final class CommonEvents {
    private CommonEvents() {}

    private static final Map<ServerLevel, Set<LevelChunk>> LOADED = new IdentityHashMap<>();
    private static boolean installed;

    public static void clearRuntime() {
        LOADED.clear();
    }

    /** 平台入口在任何模块登记之前调一次 */
    public static void install() {
        if (installed) return;
        installed = true;
        Hooks.CHUNK_LOAD.register(Hooks.Phase.FIRST, (w, c) -> LOADED.computeIfAbsent(w, k -> new HashSet<>()).add(c));
        Hooks.CHUNK_UNLOAD.register(Hooks.Phase.FIRST, (w, c) -> {
            Set<LevelChunk> loaded = LOADED.get(w);
            if (loaded != null) loaded.remove(c);
            for (BlockEntity be : c.getBlockEntities().values()) Hooks.BE_UNLOAD.forEach(l -> l.accept(be, w));
        });
    }

    /** MinecraftServer.stopServer 关这个世界之前（mixin/HookServerMixin） */
    public static void worldClosing(ServerLevel w) {
        Set<LevelChunk> loaded = LOADED.remove(w);
        if (loaded != null)
            for (LevelChunk c : loaded) for (BlockEntity be : c.getBlockEntities().values()) Hooks.BE_UNLOAD.forEach(l -> l.accept(be, w));
        for (Entity e : w.getAllEntities()) Hooks.ENTITY_UNLOAD.forEach(l -> l.accept(e, w));
    }
}
