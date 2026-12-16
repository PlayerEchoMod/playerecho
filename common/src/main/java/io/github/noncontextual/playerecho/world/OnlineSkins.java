package io.github.noncontextual.playerecho.world;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Util;

import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class OnlineSkins {
    private static final int MAX_CACHE = 256;
    private static final long TIMEOUT_SECONDS = 3;
    private static final ConcurrentHashMap<String, Optional<Property>> CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Property> PENDING = new ConcurrentHashMap<>();

    private OnlineSkins() {}

    public static void clearRuntime() {
        CACHE.clear();
        PENDING.clear();
    }

    public static Optional<Property> cached(String name) {
        return name == null ? null : CACHE.get(name.toLowerCase(Locale.ROOT));
    }

    public static CompletableFuture<Optional<Property>> fetchAsync(MinecraftServer server, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        Optional<Property> hit = CACHE.get(key);
        if (hit != null) return CompletableFuture.completedFuture(hit);
        if (server == null) return CompletableFuture.completedFuture(Optional.empty());
        return CompletableFuture.supplyAsync(() -> resolve(server, name), Util.nonCriticalIoPool())
                .orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .exceptionally(ex -> {
                    ModLog.LOG.debug("online skin lookup skipped for {}: {}", name, ex.toString());
                    return Optional.empty();
                })
                .thenApply(res -> {
                    if (CACHE.size() >= MAX_CACHE) CACHE.clear();
                    CACHE.put(key, res);
                    return res;
                });
    }

    private static Optional<Property> resolve(MinecraftServer server, String name) {
        Optional<GameProfile> fetched = server.services().profileResolver().fetchByName(name);
        if (fetched.isEmpty()) return Optional.empty();
        return fetched.get().properties().get("textures").stream().findFirst();
    }

    public static void attachPending(String botName, Property texture) {
        if (botName != null && texture != null) PENDING.put(botName.toLowerCase(Locale.ROOT), texture);
    }

    public static Property takePending(String botName) {
        return botName == null ? null : PENDING.remove(botName.toLowerCase(Locale.ROOT));
    }

    public static GameProfile withTexture(GameProfile base, Property texture) {
        if (base == null || texture == null) return base;
        var props = ImmutableMultimap.<String, Property>builder();
        base.properties().entries().forEach(e -> {
            if (!"textures".equals(e.getKey())) props.put(e.getKey(), e.getValue());
        });
        props.put("textures", texture);
        return new GameProfile(base.id(), base.name(), new PropertyMap(props.build()));
    }

    public static void clearForTests() {
        CACHE.clear();
        PENDING.clear();
    }
}
