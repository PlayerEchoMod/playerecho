package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.RawCollisionProbe;
import io.github.noncontextual.playerecho.brain.control.nav.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value=PathSearch.class,remap=false)
public abstract class PathSearchKernelObservationMixin {
    @Unique private long playerecho$relax;
    @Inject(method="step(I)I",at=@At("HEAD"),remap=false)
    private void beginStep(int budget,CallbackInfoReturnable<Integer> ci){RawCollisionProbe.privateBegin();}
    @Inject(method="step(I)I",at=@At("RETURN"),remap=false)
    private void endStep(int budget,CallbackInfoReturnable<Integer> ci){RawCollisionProbe.privateEnd();}
    @Inject(method="relax(IIIDLio/github/noncontextual/playerecho/brain/control/nav/Moves$Kind;[J)V",at=@At("HEAD"),remap=false)
    private void beginRelax(int x,int y,int z,double cost,Moves.Kind kind,long[] edits,CallbackInfo ci){playerecho$relax=RawCollisionProbe.relaxBegin();}
    @Inject(method="relax(IIIDLio/github/noncontextual/playerecho/brain/control/nav/Moves$Kind;[J)V",at=@At("RETURN"),remap=false)
    private void endRelax(int x,int y,int z,double cost,Moves.Kind kind,long[] edits,CallbackInfo ci){RawCollisionProbe.relaxEnd(playerecho$relax);playerecho$relax=0;}
    @Redirect(method="relax",at=@At(value="INVOKE",target="Lio/github/noncontextual/playerecho/brain/control/nav/Moves$Style;noise(II)D"),remap=false)
    private double noise(Moves.Style style,int x,int z){long began=RawCollisionProbe.noiseBegin();double result=style.noise(x,z);RawCollisionProbe.noiseEnd(began);return result;}
}
