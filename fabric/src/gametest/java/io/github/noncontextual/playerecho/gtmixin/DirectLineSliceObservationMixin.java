package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.DirectLineSliceProbe;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=McBlockGrid.class,remap=false)
public abstract class DirectLineSliceObservationMixin {
    @Inject(method="liveStandY(III)D",at=@At("HEAD"),remap=false)
    private void height(int x,int y,int z,CallbackInfoReturnable<Double> ci) {DirectLineSliceProbe.height(this);}
    @Inject(method="liveCollisionClear(Lnet/minecraft/world/phys/AABB;)Z",at=@At("HEAD"),remap=false)
    private void collision(AABB body,CallbackInfoReturnable<Boolean> ci) {DirectLineSliceProbe.collision(this);}
}
