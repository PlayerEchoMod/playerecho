package io.github.noncontextual.playerecho.mixin;

import net.minecraft.server.players.CachedUserNameToIdResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** p2：BotProfiles.cachedId 只读本地名字缓存（get(name) 未命中会联网） */
@Mixin(CachedUserNameToIdResolver.class)
public interface NameCacheAccessor {
    @Accessor("profilesByName") Map<String, ?> fakesoldiers$byName();
}
