package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.RawCollisionProbe;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional hooks keep the identical observer installed on the baseline A build. */
@Mixin(value=McBlockGrid.class,remap=false)
public abstract class CollisionWitnessObservationMixin {
    @Inject(method="liveWitnessBlocks(IIILnet/minecraft/world/phys/AABB;)Z",at=@At("HEAD"),remap=false,require=0)
    private void hintBegin(int x,int y,int z,AABB body,CallbackInfoReturnable<Boolean> ci){RawCollisionProbe.witnessBegin();}
    @Inject(method="liveWitnessBlocks(IIILnet/minecraft/world/phys/AABB;)Z",at=@At("RETURN"),remap=false,require=0)
    private void hintEnd(int x,int y,int z,AABB body,CallbackInfoReturnable<Boolean> ci){RawCollisionProbe.witnessEnd(ci.getReturnValue());}
    @Inject(method="liveBlockIntersects(Lnet/minecraft/world/level/chunk/LevelChunk;IIILnet/minecraft/world/phys/AABB;)Z",at=@At("HEAD"),remap=false,require=0)
    private void block(LevelChunk chunk,int x,int y,int z,AABB body,CallbackInfoReturnable<Boolean> ci){RawCollisionProbe.blockCheck();}
}
