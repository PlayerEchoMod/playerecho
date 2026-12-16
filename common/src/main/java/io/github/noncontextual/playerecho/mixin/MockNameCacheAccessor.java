package io.github.noncontextual.playerecho.mixin;

import net.minecraft.server.players.NameAndId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Set;

/** GameTest 服务器的名字缓存（只进不换的 HashSet，get(name) 取第一个同名项） */
@Mixin(targets = "net.minecraft.gametest.framework.GameTestServer$MockUserNameToIdResolver")
public interface MockNameCacheAccessor {
    @Accessor("savedIds") Set<NameAndId> fakesoldiers$saved();
}
