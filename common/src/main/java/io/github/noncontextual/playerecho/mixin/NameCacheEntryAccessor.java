package io.github.noncontextual.playerecho.mixin;

import net.minecraft.server.players.NameAndId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Date;

/** NameCacheAccessor 的条目（包内私有类） */
@Mixin(targets = "net.minecraft.server.players.CachedUserNameToIdResolver$GameProfileInfo")
public interface NameCacheEntryAccessor {
    @Accessor("nameAndId") NameAndId fakesoldiers$nameAndId();

    @Accessor("expirationDate") Date fakesoldiers$expires();
}
