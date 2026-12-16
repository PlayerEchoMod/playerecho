package io.github.noncontextual.playerecho.gtmixin;

import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Restored in the same synchronous test callback, before any world tick can run. */
@Mixin(Level.class)
public interface GeometryDebugWorldAccessor {
    @Accessor("isDebug") boolean playerecho$getDebugWorld();
    @Mutable @Accessor("isDebug") void playerecho$setDebugWorld(boolean value);
}
