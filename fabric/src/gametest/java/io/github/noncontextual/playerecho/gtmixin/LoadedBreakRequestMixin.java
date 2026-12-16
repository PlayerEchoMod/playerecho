package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.LoadedBreakProbe;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerChunkCache.class)
public abstract class LoadedBreakRequestMixin {
    @Inject(method="getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",at=@At("HEAD"))
    private void observe(int x,int z,ChunkStatus status,boolean create,CallbackInfoReturnable<ChunkAccess> ci){LoadedBreakProbe.requested(this,create);}
}
